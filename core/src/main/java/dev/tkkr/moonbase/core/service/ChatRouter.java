package dev.tkkr.moonbase.core.service;

import dev.tkkr.moonbase.core.model.AccessDecision;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.DenialReason;
import dev.tkkr.moonbase.core.model.RouteDecision;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.core.model.SenderContext;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.regex.Pattern;

public final class ChatRouter {
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+");

    private final ChannelRegistry channels;
    private final AccessController accessController;
    private final ChatStateProvider chatState;
    private final ChatPolicy policy;
    private final SlidingWindowRateLimiter rateLimiter;
    private final Clock clock;
    private final String groupBypassPermission;

    public ChatRouter(
            ChannelRegistry channels,
            AccessController accessController,
            SocialRepository socialRepository,
            ChatPolicy policy,
            Clock clock,
            String groupBypassPermission
    ) {
        this(channels, accessController, repositoryState(socialRepository), policy, clock,
                groupBypassPermission);
    }

    public ChatRouter(
            ChannelRegistry channels,
            AccessController accessController,
            ChatStateProvider chatState,
            ChatPolicy policy,
            Clock clock,
            String groupBypassPermission
    ) {
        this.channels = channels;
        this.accessController = accessController;
        this.chatState = chatState;
        this.policy = policy;
        this.rateLimiter = new SlidingWindowRateLimiter(policy.rateLimitMessages(), policy.rateLimitWindow());
        this.clock = clock;
        this.groupBypassPermission = groupBypassPermission;
    }

    public CompletionStage<RouteDecision> routeChannel(SenderContext sender, String channelId, String content) {
        ChannelDefinition channel = channels.find(channelId).orElse(null);
        if (channel == null) {
            return denied(DenialReason.UNKNOWN_CHANNEL, channelId);
        }
        RouteDecision invalid = validate(sender, content);
        if (invalid != null) {
            return CompletableFuture.completedFuture(invalid);
        }
        boolean containsLink = URL.matcher(content).find();
        return accessController.authorize(
                        sender, channel.sendPermission(), channel.bypassPermission(), containsLink)
                .<RouteDecision>thenCompose(access -> {
                    if (!access.allowed()) {
                        return denied(access.denialReason(), "");
                    }
                    return chatState.publicGroup(sender.playerId())
                            .exceptionally(error -> java.util.Optional.empty())
                            .thenApply(group -> approved(sender, channel, RouteKind.CHANNEL, channel.id(),
                                    channel.displayName(), content, Set.of(), access, group.orElse(null)));
                })
                .exceptionally(error -> new RouteDecision.Denied(DenialReason.INTERNAL_ERROR, error.getMessage()));
    }

    public CompletionStage<RouteDecision> routeDirect(
            SenderContext sender,
            UUID recipientId,
            String recipientName,
            String content
    ) {
        if (!chatState.ready(sender.playerId())) {
            return CompletableFuture.completedFuture(new RouteDecision.Denied(DenialReason.NOT_READY, ""));
        }
        return routeLinkedDirect(sender, recipientId, recipientName, content);
    }

    /** A verified account can send while offline. Direct routing needs only the recipient's social state. */
    public CompletionStage<RouteDecision> routeLinkedDirect(SenderContext sender, UUID recipientId, String recipientName,
                                                             String content) {
        RouteDecision invalid = validateContent(content);
        if (invalid != null) {
            return CompletableFuture.completedFuture(invalid);
        }
        boolean containsLink = URL.matcher(content).find();
        return accessController.authorize(sender, "", "", containsLink)
                .thenCompose(access -> {
                    if (!access.allowed()) {
                        return CompletableFuture.completedFuture(
                                new RouteDecision.Denied(access.denialReason(), ""));
                    }
                    return chatState.directState(recipientId, sender.playerId(), "global")
                            .thenApply(state -> {
                                        if (!state.settings().directMessagesEnabled()) {
                                            return (RouteDecision) new RouteDecision.Denied(
                                                    DenialReason.DIRECT_MESSAGES_DISABLED, recipientName);
                                        }
                                        if (state.ignoringSender()) {
                                            return (RouteDecision) new RouteDecision.Denied(
                                                    DenialReason.IGNORED, recipientName);
                                        }
                                        ChannelDefinition direct = syntheticChannel(
                                                "direct", "Direct", "", "", "");
                                        return approved(sender, direct, RouteKind.DIRECT,
                                                recipientId.toString(),
                                                recipientName, content, Set.of(sender.playerId(), recipientId), access, null);
                                    });
                })
                .exceptionally(error -> new RouteDecision.Denied(DenialReason.STORAGE_UNAVAILABLE, error.getMessage()));
    }

    public CompletionStage<RouteDecision> routeGroup(SenderContext sender, String content) {
        return routeGroup(sender, null, content);
    }

    public CompletionStage<RouteDecision> routeGroup(SenderContext sender, UUID groupId, String content) {
        RouteDecision invalid = validate(sender, content);
        if (invalid != null) {
            return CompletableFuture.completedFuture(invalid);
        }
        boolean containsLink = URL.matcher(content).find();
        return accessController.authorize(
                        sender, "moonbase.channel.group.send", groupBypassPermission, containsLink)
                .thenCompose(access -> {
                    if (!access.allowed()) {
                        return CompletableFuture.completedFuture(
                                new RouteDecision.Denied(access.denialReason(), ""));
                    }
                    var destination = groupId == null ? chatState.groupState(sender.playerId())
                            : chatState.groupState(sender.playerId(), groupId);
                    return destination.thenApply(state -> {
                        if (state.isEmpty()) {
                            return (RouteDecision) new RouteDecision.Denied(
                                    DenialReason.NOT_IN_GROUP, "");
                        }
                        ChatStateProvider.GroupState groupState = state.get();
                        ChannelDefinition group = syntheticChannel(
                                "group", "Group", "moonbase.channel.group.send",
                                "moonbase.channel.group.receive",
                                groupBypassPermission);
                        return approved(sender, group, RouteKind.GROUP,
                                groupState.group().id().toString(), groupState.group().label(),
                                content, groupState.members(), access, groupState.group());
                    });
                })
                .exceptionally(error -> new RouteDecision.Denied(DenialReason.STORAGE_UNAVAILABLE, error.getMessage()));
    }

    public void remove(UUID playerId) {
        rateLimiter.remove(playerId);
    }

    private RouteDecision validate(SenderContext sender, String content) {
        if (!chatState.ready(sender.playerId())) {
            return new RouteDecision.Denied(DenialReason.NOT_READY, "");
        }
        return validateContent(content);
    }

    private RouteDecision validateContent(String content) {
        if (content == null || content.isBlank() || content.length() > policy.maxMessageLength()) {
            return new RouteDecision.Denied(DenialReason.INVALID_MESSAGE, "");
        }
        for (int index = 0; index < content.length(); index++) {
            char character = content.charAt(index);
            if (Character.isISOControl(character)) {
                return new RouteDecision.Denied(DenialReason.INVALID_MESSAGE, "");
            }
        }
        return null;
    }

    private RouteDecision approved(
            SenderContext sender,
            ChannelDefinition channel,
            RouteKind routeKind,
            String routeId,
            String routeDisplayName,
            String content,
            Set<UUID> recipients,
            AccessDecision access,
            dev.tkkr.moonbase.core.model.Group style
    ) {
        Instant now = clock.instant();
        if (!sender.bypassRateLimit() && !rateLimiter.tryAcquire(sender.playerId(), now)) {
            return new RouteDecision.Denied(DenialReason.RATE_LIMITED, "");
        }
        return new RouteDecision.Approved(new ApprovedMessage(
                UUID.randomUUID(), now, routeKind, routeId, routeDisplayName, channel.id(), channel.scope(),
                sender.playerId(), sender.playerName(), sender.serverId(), access.prefix(), access.suffix(),
                content, Set.of(), null, recipients).withGroupStyle(style));
    }

    private static ChannelDefinition syntheticChannel(
            String id,
            String name,
            String sendPermission,
            String receivePermission,
            String bypassPermission
    ) {
        return new ChannelDefinition(id, name, ChannelScope.GLOBAL, sendPermission, receivePermission,
                bypassPermission, List.of(),
                "<gray>[" + name + "]</gray> <prefix><name><suffix><dark_gray>: </dark_gray><message>");
    }

    private static CompletionStage<RouteDecision> denied(DenialReason reason, String detail) {
        return CompletableFuture.completedFuture(new RouteDecision.Denied(reason, detail));
    }

    private static ChatStateProvider repositoryState(SocialRepository repository) {
        return new ChatStateProvider() {
            @Override
            public CompletionStage<DirectState> directState(
                    UUID recipientId,
                    UUID senderId,
                    String defaultChannel
            ) {
                return repository.settings(recipientId, defaultChannel)
                        .thenCombine(repository.isIgnoring(recipientId, senderId), DirectState::new)
                        .thenCombine(RequestAudience.accepts(repository, recipientId, senderId, "dmtoggle"), DirectState::withAudience);
            }

            @Override
            public CompletionStage<java.util.Optional<GroupState>> groupState(UUID playerId) {
                return groupState(playerId, null);
            }

            @Override
            public CompletionStage<java.util.Optional<GroupState>> groupState(UUID playerId, UUID groupId) {
                return repository.memberships(playerId).thenCompose(all -> {
                    var membership = all.stream().filter(m -> groupId == null
                            ? !m.inactive() : m.group().id().equals(groupId)).findFirst();
                    if (membership.isEmpty()) {
                        return CompletableFuture.completedFuture(java.util.Optional.empty());
                    }
                    return repository.groupMembers(membership.get().group().id())
                            .thenApply(members -> members.contains(playerId)
                                    ? java.util.Optional.of(new GroupState(membership.get().group(), members))
                                    : java.util.Optional.empty());
                });
            }
        };
    }
}
