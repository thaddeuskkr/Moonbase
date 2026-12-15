package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.core.service.MessageTransport;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class NetworkMessageService {
    private static final UUID CONSOLE_ID = new UUID(0, 0);
    private static final String LEGACY_SUPPRESSED_SERVER_ID = "";

    private final MessageTransport transport;
    private final BroadcastEnricher broadcastEnricher;

    public NetworkMessageService(
            MessageTransport transport,
            ItemLinkService itemLinks,
            CoordinateService coordinates,
            ExternalPlaceholderService placeholders,
            PlayerFormattingService formatting
    ) {
        this(transport, (source, origin, message) -> {
            if (!(source instanceof Player player)) {
                return placeholders.enrich(source, null, message);
            }
            return itemLinks.enrich(player, message.withFormatting(formatting.allowed(player)))
                    .thenCompose(enriched -> coordinates.enrich(player, enriched))
                    .thenCompose(enriched -> placeholders.enrich(player, origin, enriched));
        });
    }

    NetworkMessageService(
            MessageTransport transport,
            BroadcastEnricher broadcastEnricher
    ) {
        this.transport = transport;
        this.broadcastEnricher = broadcastEnricher;
    }

    public CompletionStage<Void> broadcast(CommandSource source, String content) {
        ServerConnection origin = origin(source);
        ApprovedMessage message = message(source, RouteKind.BROADCAST,
                "broadcast", "Broadcast", "broadcast", ChannelScope.GLOBAL, "", "", content, origin);
        return broadcastEnricher.enrich(source, origin, message).thenCompose(transport::publish);
    }

    /** Broadcasts {@code content} to the players on {@code servers}, which must be non-empty and free of commas. */
    public CompletionStage<Void> broadcast(CommandSource source, java.util.List<String> servers, String content) {
        if (servers.isEmpty() || servers.stream().anyMatch(server -> server.isEmpty() || server.contains(","))) {
            throw new IllegalArgumentException("Server broadcasts need named servers without commas");
        }
        ServerConnection origin = origin(source);
        ApprovedMessage message = message(source, RouteKind.SERVER_BROADCAST,
                String.join(",", servers), "Broadcast", "broadcast", ChannelScope.SERVER, "", "", content, origin);
        return broadcastEnricher.enrich(source, origin, message).thenCompose(transport::publish);
    }

    public CompletionStage<Void> clearChat(
            CommandSource source,
            ChannelDefinition channel,
            String senderPrefix,
            String senderSuffix
    ) {
        return transport.publish(message(source, RouteKind.CHAT_CLEAR,
                "chat_clear:" + channel.id(), channel.displayName(), channel.id(), channel.scope(),
                senderPrefix, senderSuffix, "", origin(source)));
    }

    public CompletionStage<Void> playerJoined(Player player, String serverId) {
        ApprovedMessage global = lifecycleMessage(
                player, serverId, "global_join", ChannelScope.GLOBAL,
                player.getUsername() + " joined the network.").asGlobalJoinMessage();
        ApprovedMessage local = lifecycleMessage(
                player, serverId, "join", ChannelScope.SERVER,
                player.getUsername() + " joined the server.").asJoinMessage();
        return publishAll(global, local);
    }

    public CompletionStage<Void> playerLeft(Player player, String serverId) {
        ApprovedMessage global = lifecycleMessage(
                player, serverId, "global_leave", ChannelScope.GLOBAL,
                player.getUsername() + " left the network.").asGlobalLeaveMessage();
        ApprovedMessage local = lifecycleMessage(
                player, serverId, "leave", ChannelScope.SERVER,
                player.getUsername() + " left the server.").asLeaveMessage();
        return publishAll(global, local);
    }

    public CompletionStage<Void> playerSwitchedServers(
            Player player,
            String previousServerId,
            String currentServerId
    ) {
        ApprovedMessage leave = lifecycleMessage(
                player, previousServerId, "leave", ChannelScope.SERVER,
                player.getUsername() + " left the server.").asLeaveMessage();
        ApprovedMessage join = lifecycleMessage(
                player, currentServerId, "join", ChannelScope.SERVER,
                player.getUsername() + " joined the server.").asJoinMessage();
        // The route fields carry old/new server IDs without changing the wire model. The existing
        // join marker and deliberately unmatched server ID make older proxies suppress this event;
        // updated proxies recognize the switch marker and route it only by permission.
        ApprovedMessage serverSwitch = new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                previousServerId, currentServerId, "presence", ChannelScope.SERVER,
                player.getUniqueId(), player.getUsername(), LEGACY_SUPPRESSED_SERVER_ID, "", "",
                player.getUsername() + " left " + previousServerId
                        + " and joined " + currentServerId + ".",
                Set.of(), null, Set.of())
                .asJoinMessage()
                .asServerSwitchMessage();
        return publishAll(leave, join, serverSwitch);
    }

    private static ApprovedMessage message(
            CommandSource source,
            RouteKind kind,
            String routeId,
            String routeDisplayName,
            String channelId,
            ChannelScope channelScope,
            String senderPrefix,
            String senderSuffix,
            String content,
            ServerConnection origin
    ) {
        Player player = source instanceof Player value ? value : null;
        UUID senderId = player == null ? CONSOLE_ID : player.getUniqueId();
        String senderName = player == null ? "Console" : player.getUsername();
        String serverId = origin == null
                ? (player == null ? "proxy" : "unknown") : origin.getServerInfo().getName();
        return new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), kind, routeId, routeDisplayName,
                channelId, channelScope, senderId, senderName, serverId,
                senderPrefix, senderSuffix, content, Set.of(), null, Set.of());
    }

    private static ServerConnection origin(CommandSource source) {
        return source instanceof Player player ? player.getCurrentServer().orElse(null) : null;
    }

    @FunctionalInterface
    interface BroadcastEnricher {
        CompletionStage<ApprovedMessage> enrich(CommandSource source, ServerConnection origin, ApprovedMessage message);
    }

    private static ApprovedMessage lifecycleMessage(
            Player player,
            String serverId,
            String routeId,
            ChannelScope scope,
            String fallbackContent
    ) {
        return new ApprovedMessage(
                UUID.randomUUID(), Instant.now(),
                scope == ChannelScope.GLOBAL ? RouteKind.BROADCAST : RouteKind.CHANNEL,
                routeId, routeId, "presence", scope,
                player.getUniqueId(), player.getUsername(), serverId,
                "", "", fallbackContent, Set.of(), null, Set.of());
    }

    private CompletionStage<Void> publishAll(ApprovedMessage... messages) {
        CompletableFuture<?>[] publishes = new CompletableFuture<?>[messages.length];
        for (int index = 0; index < messages.length; index++) {
            publishes[index] = transport.publish(messages[index]).toCompletableFuture();
        }
        return CompletableFuture.allOf(publishes);
    }
}
