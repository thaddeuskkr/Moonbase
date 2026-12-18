package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.DenialReason;
import dev.tkkr.moonbase.core.model.RouteDecision;
import dev.tkkr.moonbase.core.model.SenderContext;
import dev.tkkr.moonbase.core.service.ChatRouter;
import dev.tkkr.moonbase.core.service.GroupChannels;
import dev.tkkr.moonbase.core.service.MessageTransport;
import dev.tkkr.moonbase.velocity.state.ConversationTracker;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.ResponseKey;

import java.util.Map;
import java.util.UUID;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.Function;

public final class VelocityChatService {
    private static final Consumer<ApprovedMessage> IGNORE = message -> {};
    private volatile Function<Player, Consumer<ApprovedMessage>> onPublished = player -> IGNORE;
    private final ProxyServer proxy;
    private volatile ChatRouter router;
    private final MessageTransport transport;
    private final ConversationTracker conversations;
    private final ItemLinkService itemLinks;
    private final CoordinateService coordinates;
    private final ExternalPlaceholderService placeholders;
    private final PlayerFormattingService formatting;
    private final ResponseService responses;
    private final PerSenderTaskQueue outbound;
    private volatile java.util.function.BiPredicate<Player, Player> visible = (viewer, target) -> true;

    public VelocityChatService(
            ProxyServer proxy,
            ChatRouter router,
            MessageTransport transport,
            ConversationTracker conversations,
            ItemLinkService itemLinks,
            CoordinateService coordinates,
            ExternalPlaceholderService placeholders,
            PlayerFormattingService formatting,
            ResponseService responses,
            int maxPendingMessagesPerSender,
            Duration maxMessageAge
    ) {
        this.proxy = proxy;
        this.router = router;
        this.transport = transport;
        this.conversations = conversations;
        this.itemLinks = itemLinks;
        this.coordinates = coordinates;
        this.placeholders = placeholders;
        this.formatting = formatting;
        this.responses = responses;
        this.outbound = new PerSenderTaskQueue(
                maxPendingMessagesPerSender, maxMessageAge, java.time.Clock.systemUTC());
    }

    public void reconfigure(
            ChatRouter router,
            int maxPendingMessagesPerSender,
            Duration maxMessageAge
    ) {
        this.router = router;
        outbound.reconfigure(maxPendingMessagesPerSender, maxMessageAge);
    }

    public void onPublished(Function<Player, Consumer<ApprovedMessage>> listener) {
        onPublished = listener;
    }

    public void visibility(java.util.function.BiPredicate<Player, Player> predicate) {
        visible = predicate;
    }

    public boolean canSee(Player viewer, Player target) {
        return visible.test(viewer, target);
    }

    public CompletionStage<Void> channel(Player sender, String channelId, String content) {
        return send(sender, context -> router.routeChannel(context, channelId, content), false);
    }

    public CompletionStage<RouteDecision> interceptChannel(
            Player sender,
            String channelId,
            String content
    ) {
        return intercept(sender, context -> router.routeChannel(context, channelId, content));
    }

    public CompletionStage<Void> direct(Player sender, Player recipient, String content) {
        if (!canSee(sender, recipient)) {
            sender.sendMessage(responses.message(ResponseKey.DIRECT_OFFLINE));
            return CompletableFuture.completedFuture(null);
        }
        UUID senderId = sender.getUniqueId();
        UUID recipientId = recipient.getUniqueId();
        ServerConnection origin = sender.getCurrentServer().orElse(null);
        return handleQueueFailure(sender, outbound.submit(senderId, lease -> router.routeDirect(
                        context(sender, origin), recipientId, recipient.getUsername(), content)
                .thenCompose(decision -> publishOrExplain(lease, sender, origin, decision, false, IGNORE, () -> {
                    conversations.recordOutgoing(senderId, recipientId);
                    conversations.recordIncoming(recipientId, senderId);
                }))));
    }

    /**
     * Checks that {@code sender} may send {@code content} to {@code recipientId}, who may be offline, with the rules
     * for private messages: message validity, rate limits, mutes, links, ignores, and the recipient's direct-message
     * setting. Tells the sender why and completes false when they may not. Used for offline mail.
     */
    public CompletionStage<Boolean> authorizeDirect(Player sender, UUID recipientId, String recipientName,
                                                    String content) {
        ServerConnection origin = sender.getCurrentServer().orElse(null);
        return router.routeDirect(context(sender, origin), recipientId, recipientName, content).thenApply(decision -> {
            if (decision instanceof RouteDecision.Denied denied) {
                sender.sendMessage(responses.denial(denied.reason()));
                return false;
            }
            return true;
        });
    }

    public CompletionStage<Void> reply(Player sender, String content) {
        UUID recipientId = conversations.partner(sender.getUniqueId()).orElse(null);
        if (recipientId == null) {
            sender.sendMessage(responses.message(ResponseKey.REPLY_NOBODY));
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        }
        Player recipient = proxy.getPlayer(recipientId).orElse(null);
        if (recipient == null || !canSee(sender, recipient)) {
            sender.sendMessage(responses.message(ResponseKey.REPLY_OFFLINE));
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        }
        return direct(sender, recipient, content);
    }

    public CompletionStage<Void> group(Player sender, UUID groupId, String content) {
        return send(sender, context -> router.routeGroup(context, groupId, content), false);
    }

    public CompletionStage<RouteDecision> interceptGroup(Player sender, UUID groupId, String content) {
        return intercept(sender, context -> router.routeGroup(context, groupId, content));
    }

    public CompletionStage<Void> action(Player sender, String channelId, String content) {
        var groupId = GroupChannels.groupId(channelId);
        Function<SenderContext, CompletionStage<RouteDecision>> route =
                groupId.isPresent()
                        ? context -> router.routeGroup(context, groupId.get(), content)
                        : context -> router.routeChannel(context, channelId, content);
        return send(sender, route, true);
    }

    private CompletionStage<Void> send(
            Player sender,
            Function<SenderContext, CompletionStage<RouteDecision>> route,
            boolean action
    ) {
        ServerConnection origin = sender.getCurrentServer().orElse(null);
        var observer = onPublished.apply(sender);
        return handleQueueFailure(sender, outbound.submit(sender.getUniqueId(),
                lease -> route.apply(context(sender, origin))
                        .thenCompose(decision -> publishOrExplain(lease, sender, origin, decision, action, observer, null))));
    }

    private CompletionStage<RouteDecision> intercept(
            Player sender,
            Function<SenderContext, CompletionStage<RouteDecision>> route
    ) {
        ServerConnection origin = sender.getCurrentServer().orElse(null);
        var observer = onPublished.apply(sender);
        return outbound.submit(sender.getUniqueId(), lease -> route.apply(context(sender, origin)).thenCompose(decision -> {
            if (decision instanceof RouteDecision.Denied) {
                return CompletableFuture.completedFuture(decision);
            }
            return publishOrExplain(lease, sender, origin, decision, false, observer, null).thenApply(ignored -> decision);
        })).exceptionally(error -> {
            PerSenderTaskQueue.QueueRejectedException rejected = queueRejection(error);
            if (rejected == null) {
                throw new CompletionException(unwrap(error));
            }
            return new RouteDecision.Denied(
                    rejected.reason() == PerSenderTaskQueue.RejectionReason.FULL
                            ? DenialReason.CHAT_BACKLOG_FULL
                            : DenialReason.MESSAGE_EXPIRED,
                    "");
        });
    }

    private CompletionStage<Void> publishOrExplain(
            PerSenderTaskQueue.Lease lease,
            Player sender,
            ServerConnection origin,
            RouteDecision decision,
            boolean action,
            Consumer<ApprovedMessage> observer,
            Runnable published
    ) {
        if (!lease.active()) {
            return CompletableFuture.completedFuture(null);
        }
        if (decision instanceof RouteDecision.Denied denied) {
            sender.sendMessage(responses.denial(denied.reason()));
            return java.util.concurrent.CompletableFuture.completedFuture(null);
        }
        RouteDecision.Approved approved = (RouteDecision.Approved) decision;
        var styles = new java.util.HashSet<>(formatting.allowed(sender));
        styles.addAll(approved.message().formatting());
        var prepared = approved.message().withFormatting(styles);
        if (action) {
            prepared = prepared.asAction();
        }
        return itemLinks.enrich(sender, prepared)
                .thenCompose(message -> coordinates.enrich(sender, message))
                .thenCompose(message -> placeholders.enrich(sender, origin, message))
                .thenCompose(message -> {
                    // From here the message may be delivered, so it no longer expires.
                    if (!lease.commit()) {
                        return CompletableFuture.<Void>completedFuture(null);
                    }
                    if (published != null) {
                        published.run();
                    }
                    var result = transport.publish(message);
                    // Observe only originating publishes. A Discord failure cannot fail game chat.
                    result.thenRun(() -> observer.accept(message));
                    return result;
                })
                .exceptionally(failure -> {
                    Throwable cause = failure instanceof CompletionException && failure.getCause() != null
                            ? failure.getCause()
                            : failure;
                    ResponseKey response = cause instanceof ItemLinkService.ItemLinkException
                            ? ResponseKey.FEEDBACK_ITEM_LINK_FAILED
                            : cause instanceof CoordinateService.CoordinateException
                                    ? ResponseKey.FEEDBACK_COORDINATE_FAILED
                                    : ResponseKey.FEEDBACK_DELIVERY_FAILED;
                    if (lease.active()) {
                        sender.sendMessage(responses.message(response));
                    }
                    return null;
                });
    }

    private static SenderContext context(Player player, ServerConnection origin) {
        String serverId = origin == null ? "unknown" : origin.getServerInfo().getName();
        return new SenderContext(player.getUniqueId(), player.getUsername(), serverId,
                player.getRemoteAddress().getAddress(), Map.of(),
                player.hasPermission(Permissions.BYPASS_RATE_LIMIT));
    }

    public void remove(UUID playerId) {
        router.remove(playerId);
        outbound.remove(playerId);
    }

    private CompletionStage<Void> handleQueueFailure(
            Player sender,
            CompletionStage<Void> stage
    ) {
        return stage.exceptionally(error -> {
            PerSenderTaskQueue.QueueRejectedException rejected = queueRejection(error);
            if (rejected == null) {
                throw new CompletionException(unwrap(error));
            }
            sender.sendMessage(responses.denial(rejected.reason() == PerSenderTaskQueue.RejectionReason.FULL
                    ? DenialReason.CHAT_BACKLOG_FULL
                    : DenialReason.MESSAGE_EXPIRED));
            return null;
        });
    }

    private static PerSenderTaskQueue.QueueRejectedException queueRejection(Throwable error) {
        Throwable cause = unwrap(error);
        return cause instanceof PerSenderTaskQueue.QueueRejectedException rejected ? rejected : null;
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException
                || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
