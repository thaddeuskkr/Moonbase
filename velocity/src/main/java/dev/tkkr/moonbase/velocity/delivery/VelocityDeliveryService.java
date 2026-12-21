package dev.tkkr.moonbase.velocity.delivery;

import dev.tkkr.moonbase.utility.MentionMatcher;
import dev.tkkr.moonbase.utility.SettingsPanel;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.configuration.PlayerEnterConfigurationEvent;
import com.velocitypowered.api.event.player.configuration.PlayerEnteredConfigurationEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.Coordinates;
import dev.tkkr.moonbase.core.model.ItemLink;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.config.DiscordSettings;
import dev.tkkr.moonbase.velocity.service.PlayerFormattingService;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.state.ConversationTracker;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.velocity.state.SocialSpyService;
import dev.tkkr.moonbase.velocity.transport.RecentMessageIds;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public final class VelocityDeliveryService {
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?://|www\\.)[^\\s<>]+");

    private record MentionSettings(AppConfig.Mentions config, MentionMatcher matcher) {
        private MentionSettings(AppConfig.Mentions config) {
            this(config, new MentionMatcher(config.prefix));
        }
    }

    private record PreparedMessage(Component content, Component prefix, Component suffix,
                                   MessagePlaceholders placeholders, MentionSettings mentions,
                                   List<Integer> mentionNameStarts) {
    }

    private final ProxyServer proxy;
    private volatile ChannelRegistry channels;
    private final BiPredicate<Player, String> hasPermission;
    private volatile AppConfig.Formats formats;
    private volatile Component moonbasePrefix;
    private volatile AppConfig.Notifications notifications;
    private volatile MentionSettings mentions;
    private volatile AppConfig.ItemLinks itemLinks;
    private volatile AppConfig.Coordinates coordinates;
    private final PlayerFormattingService playerFormatting;
    private final PlayerStateService states;
    private final ResponseService responses;
    private final SocialSpyService spies;
    private final ConversationTracker conversations = new ConversationTracker();
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final RecentMessageIds recentIds = new RecentMessageIds(Duration.ofMinutes(2), Clock.systemUTC());
    private final Clock clock = Clock.systemUTC();
    private final GlobalChatBuffer globalChat = new GlobalChatBuffer(clock);
    private volatile Duration maxDeliveryAge;
    private volatile int clearLines;

    public VelocityDeliveryService(
            ProxyServer proxy,
            ChannelRegistry channels,
            BiPredicate<Player, String> hasPermission,
            AppConfig.Formats formats,
            AppConfig.Notifications notifications,
            AppConfig.Mentions mentions,
            AppConfig.ItemLinks itemLinks,
            AppConfig.Coordinates coordinates,
            PlayerFormattingService playerFormatting,
            PlayerStateService states,
            SocialSpyService spies,
            int clearLines,
            Duration maxDeliveryAge,
            ResponseService responses
    ) {
        this.proxy = proxy;
        this.responses = responses;
        this.channels = channels;
        this.hasPermission = hasPermission;
        this.formats = formats;
        this.moonbasePrefix = miniMessage.deserialize(formats.responsePrefix);
        this.notifications = notifications;
        this.mentions = new MentionSettings(mentions);
        this.itemLinks = itemLinks;
        this.coordinates = coordinates;
        this.playerFormatting = playerFormatting;
        this.states = states;
        this.spies = spies;
        this.clearLines = clearLines;
        this.maxDeliveryAge = maxDeliveryAge;
    }

    public ConversationTracker conversations() {
        return conversations;
    }

    public void reconfigure(
            ChannelRegistry channels,
            AppConfig.Formats formats,
            AppConfig.Notifications notifications,
            AppConfig.Mentions mentions,
            AppConfig.ItemLinks itemLinks,
            AppConfig.Coordinates coordinates,
            int clearLines,
            Duration maxDeliveryAge
    ) {
        this.channels = channels;
        this.formats = formats;
        this.moonbasePrefix = miniMessage.deserialize(formats.responsePrefix);
        this.notifications = notifications;
        this.mentions = new MentionSettings(mentions);
        this.itemLinks = itemLinks;
        this.coordinates = coordinates;
        this.clearLines = clearLines;
        this.maxDeliveryAge = maxDeliveryAge;
    }

    @FunctionalInterface
    public interface PrivateNotice {
        // Presence announcements already represent the public join or leave and have no private sender.
        void send(UUID recipient, UUID sender, String text);
    }

    private volatile PrivateNotice notice = (id, sender, text) -> {};
    private volatile Consumer<ApprovedMessage> alerts = message -> {};

    public void onAlert(Consumer<ApprovedMessage> listener) {
        alerts = listener;
    }

    public void onPrivateNotice(PrivateNotice listener) {
        notice = listener;
    }

    public void deliverDiscord(DiscordSettings.Talkback route, String name, String text) {
        var channel = channels.find(route.channel()).orElse(null);
        String template = formats.discordFormat(route.channel());
        if (channel == null || template == null) {
            return;
        }
        Component line = miniMessage.deserialize(template,
                Placeholder.unparsed("channel", channel.displayName()),
                Placeholder.unparsed("name", name), Placeholder.unparsed("message", text));
        for (Player player : proxy.getAllPlayers()) {
            if (player.getCurrentServer().filter(server -> route.includes(server.getServerInfo().getName())).isPresent()
                    && states.isLoaded(player.getUniqueId()) && states.enabled(player.getUniqueId(), "channel-" + channel.id())
                    && canReceive(player, channel.id())) {
                player.sendMessage(line);
            }
        }
    }

    public void deliver(ApprovedMessage message) {
        Instant expires = message.createdAt().plus(maxDeliveryAge);
        if (expires.isBefore(clock.instant())) {
            return;
        }
        if (!recentIds.first(message.messageId())) {
            return;
        }
        if (message.routeKind() == RouteKind.ALERT) {
            alerts.accept(message);
            return;
        }
        PreparedMessage prepared = prepare(message);
        boolean globalChannel = message.channelScope() == ChannelScope.GLOBAL && !isLifecycleMessage(message)
                && (message.routeKind() == RouteKind.CHANNEL || message.routeKind() == RouteKind.CHAT_CLEAR);
        Map<String, Component> rendered = globalChannel ? new ConcurrentHashMap<>() : new HashMap<>();
        if (isAddressed(message)) {
            deliverAddressed(message, prepared, rendered);
            return;
        }
        if (message.hasGlobalJoinMarker() || message.hasGlobalLeaveMarker() || message.hasLocalPresenceCopyMarker()) {
            deliverPresence(message, prepared, rendered, expires);
            return;
        }
        for (Player player : proxy.getAllPlayers()) {
            if (globalChannel) {
                globalChat.deliver(player, expires,
                        () -> deliverTo(player, message, prepared, rendered));
            } else {
                deliverTo(player, message, prepared, rendered);
            }
        }
    }

    private void deliverPresence(ApprovedMessage message, PreparedMessage prepared, Map<String, Component> rendered,
                                 Instant expires) {
        boolean joined = message.hasGlobalJoinMarker() || message.hasJoinMarker();
        String key = joined ? Friendship.JOIN_ALERTS : Friendship.LEAVE_ALERTS;
        boolean localEnabled = joined ? notifications.localJoin : notifications.localLeave;
        List<Player> interested = new ArrayList<>();
        for (Player viewer : proxy.getAllPlayers()) {
            if (viewer.getUniqueId().equals(message.senderId())) continue;
            // Pick exactly one of the two copies even when general announcements are muted.
            boolean local = localEnabled && isOnServer(viewer, message.senderServerId())
                    && !viewer.hasPermission(Permissions.BYPASS_GLOBAL_PLAYER_NOTIFICATIONS);
            if (local != message.hasLocalPresenceCopyMarker()) continue;
            if (states.enabled(viewer.getUniqueId(), key)) {
                interested.add(viewer);
            } else {
                deliverTo(viewer, message, prepared, rendered);
            }
        }
        if (interested.isEmpty()) return;
        states.presenceFriends(message.senderId()).exceptionally(error -> Set.of()).thenAccept(friends -> {
            if (expires.isBefore(clock.instant())) return;
            for (Player viewer : interested) {
                UUID id = viewer.getUniqueId();
                if (!viewer.isActive() || !states.isLoaded(id)) continue;
                if (friends.contains(id) && states.enabled(id, key) && !states.isIgnoring(id, message.senderId())) {
                    SettingsPanel.friendPresence(responses.dashboard(viewer::sendMessage), message.senderName(), joined);
                    notice.send(id, null, message.senderName() + (joined ? " joined Minecraft." : " left Minecraft."));
                } else {
                    deliverTo(viewer, message, prepared, rendered);
                }
            }
        });
    }

    private void deliverTo(Player player, ApprovedMessage message, PreparedMessage prepared, Map<String, Component> rendered) {
        // An unsubscribed channel must not reappear as a social spy copy.
        if (message.routeKind() == RouteKind.CHANNEL && !isLifecycleMessage(message)
                && !player.getUniqueId().equals(message.senderId())
                && !states.enabled(player.getUniqueId(), "channel-" + message.channelId())) return;
        if (shouldReceive(player, message)) {
            if (message.routeKind() == RouteKind.CHAT_CLEAR
                    && !hasPermission.test(player, Permissions.BYPASS_CHAT_CLEAR)) {
                int lines = clearLines;
                for (int line = 0; line < lines; line++) {
                    player.sendMessage(Component.empty());
                }
            }
            player.sendMessage(render(message, player, prepared, rendered));
        } else if (shouldSpy(player, message)) {
            player.sendMessage(renderSpy(message, player, prepared, rendered));
        }
    }

    @Subscribe
    public void enteringConfiguration(PlayerEnterConfigurationEvent event) {
        globalChat.begin(event.player());
    }

    @Subscribe
    public void enteredConfiguration(PlayerEnteredConfigurationEvent event) {
        globalChat.entered(event.player());
    }

    public void flushGlobalChat() {
        globalChat.flushReady();
    }

    @Subscribe
    public void connected(ServerPostConnectEvent event) {
        globalChat.finish(event.getPlayer());
    }

    @Subscribe
    public void disconnected(DisconnectEvent event) {
        globalChat.disconnect(event.getPlayer());
    }

    private void deliverAddressed(
            ApprovedMessage message,
            PreparedMessage prepared,
            Map<String, Component> rendered
    ) {
        UUID groupId = null;
        if (message.routeKind() == RouteKind.GROUP) {
            try {
                groupId = UUID.fromString(message.routeId());
            } catch (IllegalArgumentException malformed) {
                return;
            }
        }
        for (UUID recipientId : message.recipients()) {
            if (groupId != null && (!states.isGroupMember(recipientId, groupId)
                    || (!recipientId.equals(message.senderId()) && !states.enabled(recipientId, "group-" + groupId)))) {
                continue;
            }
            Player player = proxy.getPlayer(recipientId).orElse(null);
            if (player == null || !shouldReceive(player, message)) continue;
            player.sendMessage(render(message, player, prepared, rendered));
            if (message.routeKind() == RouteKind.DIRECT) {
                conversations.delivered(recipientId, message.senderId(), message.recipients());
                if (!recipientId.equals(message.senderId())) {
                    notice.send(recipientId, message.senderId(), "Minecraft whisper from " + message.senderName() + ": " + message.content());
                }
            }
        }
        for (UUID spyId : spies.enabledPlayers()) {
            // A blocked or muted original must never return as a spy copy.
            if (message.recipients().contains(spyId)) {
                continue;
            }
            proxy.getPlayer(spyId).ifPresent(player -> {
                if (shouldSpy(player, message)) {
                    player.sendMessage(renderSpy(message, player, prepared, rendered));
                }
            });
        }
    }

    private static boolean isAddressed(ApprovedMessage message) {
        return message.routeKind() == RouteKind.DIRECT || message.routeKind() == RouteKind.GROUP;
    }

    private boolean shouldReceive(Player player, ApprovedMessage message) {
        if ((message.hasJoinMarker() || message.hasGlobalJoinMarker()) && !states.enabled(player.getUniqueId(), "joins")
                || (message.hasLeaveMarker() || message.hasGlobalLeaveMarker()) && !states.enabled(player.getUniqueId(), "leaves")) {
            return false;
        }
        // A player never sees their own presence notices, including the leave announced when they vanish.
        if ((message.hasJoinMarker() || message.hasGlobalJoinMarker()
                || message.hasLeaveMarker() || message.hasGlobalLeaveMarker()
                || message.hasServerSwitchMarker())
                && player.getUniqueId().equals(message.senderId())) {
            return false;
        }
        if (message.hasServerSwitchMarker()) {
            return player.hasPermission(Permissions.BYPASS_GLOBAL_PLAYER_NOTIFICATIONS);
        }
        if (message.hasJoinMarker() || message.hasLeaveMarker()) {
            boolean globalPlayerNotifications = player.hasPermission(
                    Permissions.BYPASS_GLOBAL_PLAYER_NOTIFICATIONS);
            return !globalPlayerNotifications
                    && localNotificationEnabled(message, notifications)
                    && isOnServer(player, message.senderServerId());
        }
        if (message.hasGlobalJoinMarker() || message.hasGlobalLeaveMarker()) {
            boolean globalPlayerNotifications = player.hasPermission(
                    Permissions.BYPASS_GLOBAL_PLAYER_NOTIFICATIONS);
            boolean globalEnabled = message.hasGlobalJoinMarker()
                    ? notifications.globalJoin
                    : notifications.globalLeave;
            if (!globalEnabled && !globalPlayerNotifications) {
                return false;
            }
            boolean localEnabled = message.hasGlobalJoinMarker()
                    ? notifications.localJoin
                    : notifications.localLeave;
            return globalPlayerNotifications
                    || !localEnabled
                    || !isOnServer(player, message.senderServerId());
        }
        if (message.routeKind() == RouteKind.BROADCAST) {
            return true;
        }
        if (message.routeKind() == RouteKind.SERVER_BROADCAST) {
            return !targetServer(player, message).isEmpty();
        }
        if (message.routeKind() == RouteKind.CHAT_CLEAR) {
            return message.channelScope() == ChannelScope.GLOBAL || isOnServer(player, message.senderServerId());
        }
        if (!states.isLoaded(player.getUniqueId())) {
            return false;
        }
        if (message.routeKind() != RouteKind.CHANNEL) {
            if (!message.recipients().contains(player.getUniqueId())) {
                return false;
            }
            if (player.getUniqueId().equals(message.senderId())) {
                return true;
            }
            if (states.isIgnoring(player.getUniqueId(), message.senderId())) {
                return false;
            }
            if (message.routeKind() == RouteKind.DIRECT) {
                return states.directEnabled(player.getUniqueId());
            }
            return hasPermission.test(player, "moonbase.channel.group.receive")
                    || hasPermission.test(player, Permissions.BYPASS_CHANNEL_RESTRICTIONS);
        }
        if (message.channelScope() == ChannelScope.SERVER && !isOnServer(player, message.senderServerId())) {
            return false;
        }
        UUID viewerId = player.getUniqueId();
        if (!viewerId.equals(message.senderId()) && states.isIgnoring(viewerId, message.senderId())) {
            return false;
        }
        return canReceive(player, message.channelId());
    }

    private boolean canReceive(Player player, String channelId) {
        ChannelDefinition channel = channels.find(channelId).orElse(null);
        return channel != null && (hasPermission.test(player, channel.receivePermission())
                || hasPermission.test(player, channel.bypassPermission())
                || (!Permissions.BYPASS_CHANNEL_RESTRICTIONS.equals(channel.bypassPermission())
                        && hasPermission.test(player, Permissions.BYPASS_CHANNEL_RESTRICTIONS)));
    }

    private boolean shouldSpy(Player player, ApprovedMessage message) {
        if (isLifecycleMessage(message)
                || message.routeKind() == RouteKind.BROADCAST
                || message.routeKind() == RouteKind.SERVER_BROADCAST
                || message.routeKind() == RouteKind.CHAT_CLEAR
                || player.getUniqueId().equals(message.senderId())) {
            return false;
        }
        return spies.enabled(player.getUniqueId())
                && hasPermission.test(player, Permissions.command("socialspy"));
    }

    private Component render(
            ApprovedMessage message,
            Player viewer,
            PreparedMessage prepared,
            Map<String, Component> rendered
    ) {
        String template = selectTemplate(message, viewer.getUniqueId(), channels, formats);
        return renderTemplate(template, message, viewer, prepared, rendered);
    }

    public List<String> placeholderTemplates(ApprovedMessage message) {
        AppConfig.Formats current = formats;
        List<String> templates = new ArrayList<>(3);
        templates.add(selectTemplate(message, message.senderId(), channels, current));
        if (message.routeKind() == RouteKind.DIRECT) {
            templates.add(current.directIncoming);
        }
        if (message.routeKind() != RouteKind.BROADCAST && message.routeKind() != RouteKind.SERVER_BROADCAST) {
            templates.add(spyTemplate(message, current));
        }
        return templates;
    }

    static String selectTemplate(
            ApprovedMessage message,
            UUID viewerId,
            ChannelRegistry channels,
            AppConfig.Formats formats
    ) {
        String lifecycleTemplate = lifecycleTemplate(message, formats);
        if (lifecycleTemplate != null) {
            return lifecycleTemplate;
        }
        if (message.hasActionMarker()) {
            return formats.me;
        }
        if (message.routeKind() == RouteKind.DIRECT) {
            return viewerId.equals(message.senderId())
                    ? formats.directOutgoing
                    : formats.directIncoming;
        }
        if (message.routeKind() == RouteKind.GROUP) {
            return formats.group;
        }
        if (message.routeKind() == RouteKind.BROADCAST || message.routeKind() == RouteKind.SERVER_BROADCAST) {
            return formats.broadcast;
        }
        if (message.routeKind() == RouteKind.CHAT_CLEAR) {
            return formats.chatClear;
        }
        return channels.find(message.channelId())
                .map(ChannelDefinition::format)
                .orElse("<message>");
    }

    private Component renderSpy(
            ApprovedMessage message,
            Player viewer,
            PreparedMessage prepared,
            Map<String, Component> rendered
    ) {
        return renderTemplate(spyTemplate(message, formats), message, viewer, prepared, rendered);
    }

    static String spyTemplate(ApprovedMessage message, AppConfig.Formats formats) {
        return message.routeKind() == RouteKind.DIRECT ? formats.socialSpyDirect : formats.socialSpy;
    }

    private PreparedMessage prepare(ApprovedMessage message) {
        MessagePlaceholders placeholders = new MessagePlaceholders(message.resolvedPlaceholders());
        Component content = playerFormatting.render(message.content(), message.formatting());
        content = linkItems(content, message.itemLink());
        content = linkCoordinates(
                content, message.findCoordinates().orElse(null), message.senderServerId());
        content = linkify(content);
        content = placeholders.replaceInPlayerChat(content);
        MentionSettings mentionSettings = mentions;
        List<Integer> nameStarts = mentionSettings.config().enabled
                ? mentionSettings.matcher().findNameStarts(message.content()) : List.of();
        return new PreparedMessage(
                content, trustedMeta(message.senderPrefix()), trustedMeta(message.senderSuffix()), placeholders,
                mentionSettings, nameStarts);
    }

    private Component renderTemplate(
            String template,
            ApprovedMessage message,
            Player viewer,
            PreparedMessage prepared,
            Map<String, Component> rendered
    ) {
        Component baseContent = prepared.content();
        Component content = !prepared.mentionNameStarts().isEmpty()
                ? mention(message, viewer, prepared)
                : baseContent;
        String targetServer = targetServer(viewer, message);
        if (content == baseContent) {
            return rendered.computeIfAbsent(template + '\0' + targetServer,
                    ignored -> deserializeTemplate(template, message, baseContent, prepared, targetServer));
        }
        return deserializeTemplate(template, message, content, prepared, targetServer);
    }

    /**
     * Returns the server through which {@code viewer} receives a server broadcast: their own server when the broadcast
     * names it, otherwise an empty string. A viewer on another server, or any network-wide message, gets none.
     */
    private static String targetServer(Player viewer, ApprovedMessage message) {
        if (message.routeKind() != RouteKind.SERVER_BROADCAST) {
            return "";
        }
        List<String> targets = message.targetServers();
        return viewer.getCurrentServer()
                .map(connection -> connection.getServerInfo().getName())
                .filter(targets::contains)
                .orElse("");
    }

    private Component deserializeTemplate(
            String template,
            ApprovedMessage message,
            Component content,
            PreparedMessage prepared,
            String targetServer
    ) {
        Component sender = Component.text(message.senderName());
        if ((message.routeKind() == RouteKind.CHANNEL || message.routeKind() == RouteKind.GROUP
                || message.routeKind() == RouteKind.DIRECT) && message.senderName().matches("[a-zA-Z0-9_.-]+")) {
            sender = sender.clickEvent(ClickEvent.runCommand("/profile " + message.senderName()));
        }
        Component target = Component.text(message.routeDisplayName());
        if (message.routeKind() == RouteKind.GROUP) {
            target = target.color(message.groupColour().map(NamedTextColor.NAMES::value).orElse(null));
        } else if (message.routeKind() == RouteKind.CHANNEL && !message.groupTag().isEmpty()) {
            sender = Component.empty().append(Component.text("[" + message.groupTag() + "] ",
                    message.groupColour().map(NamedTextColor.NAMES::value).orElse(NamedTextColor.GRAY))).append(sender);
        }
        TagResolver.Builder placeholders = TagResolver.builder()
                .resolver(Placeholder.component("moonbase_prefix", moonbasePrefix))
                .resolver(Placeholder.component("prefix", prepared.prefix()))
                .resolver(Placeholder.component("name", sender))
                .resolver(Placeholder.component("user", sender))
                .resolver(Placeholder.component("suffix", prepared.suffix()))
                .resolver(Placeholder.component("target", target))
                .resolver(Placeholder.component("channel", target))
                .resolver(Placeholder.unparsed("server", message.senderServerId()))
                .resolver(Placeholder.unparsed("old_server", message.routeId()))
                .resolver(Placeholder.unparsed("new_server", message.routeDisplayName()))
                .resolver(Placeholder.unparsed("target_server", targetServer))
                .resolver(Placeholder.component("message", content));
        try {
            String resolved = prepared.placeholders().insertInTemplate(template, placeholders);
            return miniMessage.deserialize(resolved, placeholders.build());
        } catch (RuntimeException malformedTemplate) {
            if (isLifecycleMessage(message)) {
                return Component.text(message.content(), NamedTextColor.YELLOW);
            }
            if (message.hasActionMarker()) {
                return Component.text("* ", NamedTextColor.GRAY)
                        .append(Component.text(message.senderName() + " ", NamedTextColor.WHITE))
                        .append(content);
            }
            return Component.text("[Moonbase] ", NamedTextColor.DARK_GRAY)
                    .append(Component.text(message.senderName() + ": ", NamedTextColor.WHITE))
                    .append(content);
        }
    }

    private static String lifecycleTemplate(
            ApprovedMessage message,
            AppConfig.Formats formats
    ) {
        if (message.hasServerSwitchMarker()) {
            return formats.serverSwitch;
        }
        if (message.hasGlobalJoinMarker()) {
            return formats.globalJoin;
        }
        if (message.hasGlobalLeaveMarker()) {
            return formats.globalLeave;
        }
        if (message.hasJoinMarker()) {
            return formats.join;
        }
        if (message.hasLeaveMarker()) {
            return formats.leave;
        }
        return null;
    }

    private static boolean isLifecycleMessage(ApprovedMessage message) {
        return message.hasServerSwitchMarker()
                || message.hasGlobalJoinMarker() || message.hasGlobalLeaveMarker()
                || message.hasJoinMarker() || message.hasLeaveMarker();
    }

    private static boolean localNotificationEnabled(
            ApprovedMessage message,
            AppConfig.Notifications notifications
    ) {
        if (message.hasJoinMarker()) {
            return notifications.localJoin;
        }
        if (message.hasLeaveMarker()) {
            return notifications.localLeave;
        }
        return true;
    }

    private static boolean isOnServer(Player player, String serverId) {
        return player.getCurrentServer()
                .map(connection -> connection.getServerInfo().getName().equals(serverId))
                .orElse(false);
    }

    private Component mention(ApprovedMessage message, Player viewer, PreparedMessage prepared) {
        if (viewer.getUniqueId().equals(message.senderId())) {
            return prepared.content();
        }
        String username = viewer.getUsername();
        if (!MentionMatcher.matchesName(message.content(), prepared.mentionNameStarts(), username)) {
            return prepared.content();
        }
        AppConfig.Mentions mentions = prepared.mentions().config();
        if (mentions.playSound && states.enabled(viewer.getUniqueId(), "sounds")) {
            try {
                viewer.playSound(Sound.sound(
                        Key.key(mentions.sound), Sound.Source.PLAYER,
                        mentions.soundVolume, mentions.soundPitch));
            } catch (RuntimeException ignored) {
                // Invalid sound identifiers are handled as a silent mention.
            }
        }
        if (!states.enabled(viewer.getUniqueId(), "highlights")) {
            return prepared.content();
        }
        return prepared.content().replaceText(TextReplacementConfig.builder()
                .match(prepared.mentions().matcher().highlightPattern(username))
                .replacement((match, builder) -> {
                    try {
                        return miniMessage.deserialize(mentions.highlightFormat,
                                Placeholder.unparsed("mention", match.group()));
                    } catch (RuntimeException malformedFormat) {
                        return Component.text(match.group(), NamedTextColor.YELLOW);
                    }
                })
                .build());
    }

    private Component trustedMeta(String input) {
        if (input.isEmpty()) {
            return Component.empty();
        }
        try {
            return miniMessage.deserialize(input);
        } catch (RuntimeException malformedMeta) {
            return Component.text(input);
        }
    }

    private Component linkItems(Component input, ItemLink item) {
        if (item == null) {
            return input;
        }
        Component display;
        try {
            display = miniMessage.deserialize(itemLinks.format,
                    Placeholder.unparsed("amount", Integer.toString(item.amount())),
                    Placeholder.unparsed("item_name", item.displayName()));
        } catch (RuntimeException malformedFormat) {
            display = Component.text("[" + item.amount() + "x " + item.displayName() + "]",
                    NamedTextColor.AQUA);
        }
        try {
            display = display.hoverEvent(HoverEvent.showItem(Key.key(item.itemId()), item.amount()));
        } catch (RuntimeException invalidItemIdentifier) {
            display = display.hoverEvent(HoverEvent.showText(Component.text(item.displayName())));
        }
        Component replacement = display;
        Component result = input;
        for (String placeholder : itemLinks.placeholders) {
            result = result.replaceText(TextReplacementConfig.builder()
                    .matchLiteral(placeholder)
                    .replacement(replacement)
                    .build());
        }
        return result;
    }

    private Component linkCoordinates(Component input, Coordinates value, String serverId) {
        if (value == null) {
            return input;
        }
        Component display;
        try {
            display = miniMessage.deserialize(coordinates.format,
                    Placeholder.unparsed("x", Integer.toString(value.x())),
                    Placeholder.unparsed("y", Integer.toString(value.y())),
                    Placeholder.unparsed("z", Integer.toString(value.z())),
                    Placeholder.unparsed("world", value.world()),
                    Placeholder.unparsed("server", serverId));
        } catch (RuntimeException malformedFormat) {
            display = Component.text(
                    "[" + value.x() + ", " + value.y() + ", " + value.z() + "]",
                    NamedTextColor.AQUA);
        }
        Component replacement = display;
        Component result = input;
        for (String placeholder : coordinates.placeholders) {
            result = result.replaceText(TextReplacementConfig.builder()
                    .matchLiteral(placeholder)
                    .replacement(replacement)
                    .build());
        }
        return result;
    }

    private static Component linkify(Component input) {
        return input.replaceText(TextReplacementConfig.builder()
                .match(URL)
                .replacement((match, builder) -> {
                    String visible = match.group();
                    String url = visible.regionMatches(true, 0, "www.", 0, 4)
                            ? "https://" + visible
                            : visible;
                    return builder.color(NamedTextColor.AQUA)
                            .clickEvent(ClickEvent.openUrl(url))
                            .hoverEvent(HoverEvent.showText(Component.text("Open link")));
                })
                .build());
    }
}
