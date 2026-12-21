package dev.tkkr.moonbase.velocity.delivery;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.ServerInfo;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.Coordinates;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.InMemorySocialRepository;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.config.ConfigLoader;
import dev.tkkr.moonbase.velocity.config.DiscordSettings;
import dev.tkkr.moonbase.velocity.service.PlayerFormattingService;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.velocity.state.SocialSpyService;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VelocityDeliveryServiceTest {
    @Test
    void discordChecksServerAndChannelPermissionAndTreatsTextLiterally(@TempDir Path directory) throws Exception {
        var received = new AtomicReference<Component>();
        var denied = new AtomicReference<Component>();
        var elsewhere = new AtomicReference<Component>();
        Player viewer = playerOnServer(UUID.randomUUID(), "lobby", received);
        var players = List.of(viewer, playerOnServer(UUID.randomUUID(), "lobby", denied),
                playerOnServer(UUID.randomUUID(), "staff", elsewhere));
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> method.getName().equals("getAllPlayers")
                        ? players : defaultValue(method.getReturnType()));
        var loader = new ConfigLoader();
        loader.load(directory);
        Files.writeString(directory.resolve("config.yml"), """
                - id: builders
                  aliases: [b]
                  display-name: Builders
                  scope: GLOBAL
                  format: '<message>'
                  discord-format: '[D/<channel>] <name> - <message>'
                """, java.nio.file.StandardOpenOption.APPEND);
        var config = loader.load(directory);
        var channels = new ChannelRegistry(config.channelDefinitions());
        var states = new PlayerStateService(new InMemorySocialRepository(), channels, "global");
        for (Player player : players) {
            states.activate(player.getUniqueId());
            states.load(player.getUniqueId()).toCompletableFuture().join();
        }
        var route = new DiscordSettings.Route();
        route.servers = List.of("lobby");
        route.talkback = java.util.Map.of("123456789012345679", "global", "123456789012345680", "local",
                "123456789012345681", "b");
        config.discord.routes.put("smp", route);
        config.discord.botEnabled = true;
        config.discord.validate(channels, key -> "fake");
        var delivery = new VelocityDeliveryService(proxy, channels,
                (player, permission) -> player == players.get(1)
                        ? permission.equals(Permissions.channelReceive("local"))
                        : permission.equals(Permissions.channelReceive("global"))
                                || permission.equals(Permissions.channelReceive("builders")),
                config.formats, config.notifications, config.mentions, config.itemLinks, config.coordinates,
                new PlayerFormattingService(), states, new SocialSpyService(), 50, Duration.ofSeconds(30), null);
        delivery.deliverDiscord(config.discord.talkback().get("123456789012345679"),
                "<red>Alice", "<click:run_command:'/op Alice'>hello");
        assertEquals("[Discord] G <red>Alice » <click:run_command:'/op Alice'>hello",
                PlainTextComponentSerializer.plainText().serialize(received.get()));
        assertNull(denied.get());
        assertNull(elsewhere.get());

        received.set(null);
        delivery.deliverDiscord(config.discord.talkback().get("123456789012345680"), "Bob", "hello");
        assertEquals("[Discord] Bob » hello", PlainTextComponentSerializer.plainText().serialize(denied.get()));
        assertNull(received.get());
        assertNull(elsewhere.get());

        denied.set(null);
        delivery.deliverDiscord(config.discord.talkback().get("123456789012345681"), "Sam", "hi");
        assertEquals("[D/Builders] Sam - hi", PlainTextComponentSerializer.plainText().serialize(received.getAndSet(null)));
        states.setPreference(viewer.getUniqueId(), "channel-builders", false).toCompletableFuture().join();
        delivery.deliverDiscord(config.discord.talkback().get("123456789012345681"), "Sam", "muted");
        assertNull(received.get());
        assertNull(denied.get());
        assertNull(elsewhere.get());
    }

    @Test
    void taggedViewerGetsHighlightsAndOnePingWhileOtherViewersShareTheNormalRender() {
        MentionViewer sender = new MentionViewer("Alice");
        MentionViewer tagged = new MentionViewer("Alex");
        MentionViewer bystander = new MentionViewer("Sam");
        String content = "hi (@aLeX) @Alex @Alice";

        deliverBroadcast(sender, content, tagged, sender, bystander);

        assertEquals(content, plain(sender.received().get()));
        assertSame(sender.received().get(), bystander.received().get());
        assertEquals(content, plain(tagged.received().get()));
        MiniMessage miniMessage = MiniMessage.miniMessage();
        assertFalse(miniMessage.serialize(sender.received().get()).contains("<gold>"));
        String highlighted = miniMessage.serialize(tagged.received().get());
        assertTrue(highlighted.contains("<gold>@aLeX"));
        assertTrue(highlighted.contains("<gold>@Alex"));
        assertEquals(1, tagged.sounds().get());
        assertEquals(0, sender.sounds().get());
        assertEquals(0, bystander.sounds().get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"hello Alex", "email me at hello@Alex.example", "hello @Alex_", "hello @Ale"})
    void messagesWithoutAMatchingMentionShareTheNormalRender(String content) {
        MentionViewer sender = new MentionViewer("Alice");
        MentionViewer first = new MentionViewer("Alex");
        MentionViewer second = new MentionViewer("Sam");

        deliverBroadcast(sender, content, first, second);

        assertEquals(content, plain(first.received().get()));
        assertSame(first.received().get(), second.received().get());
        assertEquals(0, first.sounds().get());
        assertEquals(0, second.sounds().get());
    }

    @Test
    void customPrefixAndPunctuatedUsernameStillMatch() {
        MentionViewer sender = new MentionViewer("Alice");
        MentionViewer tagged = new MentionViewer(".Alex");
        MentionViewer bystander = new MentionViewer("Alex");
        AppConfig config = new AppConfig();
        config.mentions.prefix = "Tag:";
        config.mentions.playSound = false;
        String content = "hi (tAG:.aLeX)";

        deliverBroadcast(config, sender, content, tagged, bystander);

        assertEquals(content, plain(tagged.received().get()));
        assertTrue(MiniMessage.miniMessage().serialize(tagged.received().get()).contains("<gold>tAG:.aLeX"));
        assertFalse(MiniMessage.miniMessage().serialize(bystander.received().get()).contains("<gold>"));
        assertEquals(0, tagged.sounds().get());
    }

    @Test
    void disabledMentionsShareTheSameUnhighlightedRender() {
        MentionViewer sender = new MentionViewer("Alice");
        MentionViewer tagged = new MentionViewer("Alex");
        MentionViewer bystander = new MentionViewer("Sam");
        AppConfig config = new AppConfig();
        config.mentions.enabled = false;

        deliverBroadcast(config, sender, "hi @Alex", tagged, bystander);

        assertSame(tagged.received().get(), bystander.received().get());
        assertFalse(MiniMessage.miniMessage().serialize(tagged.received().get()).contains("<gold>"));
        assertEquals(0, tagged.sounds().get());
    }

    @Test
    void socialSpyShowsTheOriginOfLocalChatToAViewerOnAnotherServer() {
        AtomicReference<Component> localReceived = new AtomicReference<>();
        AtomicReference<Component> spyReceived = new AtomicReference<>();
        AtomicReference<Component> remoteReceived = new AtomicReference<>();
        Player localViewer = playerOnServer(UUID.randomUUID(), "survival", localReceived);
        Player remoteSpy = playerOnServer(UUID.randomUUID(), "lobby", spyReceived);
        Player remoteViewer = playerOnServer(UUID.randomUUID(), "lobby", remoteReceived);
        List<Player> players = List.of(localViewer, remoteSpy, remoteViewer);
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> method.getName().equals("getAllPlayers")
                        ? players : defaultValue(method.getReturnType()));
        ChannelDefinition local = new ChannelDefinition("local", "Local", ChannelScope.SERVER,
                "send", "receive", "bypass", List.of(), "<name>: <message>");
        ChannelRegistry channels = new ChannelRegistry(List.of(local));
        PlayerStateService states = new PlayerStateService(new InMemorySocialRepository(), channels, "local");
        for (Player player : players) {
            states.activate(player.getUniqueId());
            states.load(player.getUniqueId()).toCompletableFuture().join();
        }
        SocialSpyService spies = new SocialSpyService();
        spies.set(localViewer.getUniqueId(), true);
        spies.set(remoteSpy.getUniqueId(), true);
        Set<String> permissions = Set.of(local.receivePermission(), Permissions.command("socialspy"));
        AtomicInteger remoteChannelChecks = new AtomicInteger();
        AppConfig config = new AppConfig();
        VelocityDeliveryService delivery = new VelocityDeliveryService(
                proxy, channels, (player, permission) -> {
                    if (player != localViewer && permission.equals(local.receivePermission())) {
                        remoteChannelChecks.incrementAndGet();
                    }
                    return permissions.contains(permission);
                },
                config.formats, config.notifications, config.mentions, config.itemLinks, config.coordinates,
                new PlayerFormattingService(), states, spies, 50, Duration.ofSeconds(30), null);

        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "local", "Local", "local", ChannelScope.SERVER,
                UUID.randomUUID(), "Alice", "survival", "", "", "hello", Set.of(), null, Set.of()));

        assertEquals("Alice: hello", plain(localReceived.get()));
        assertEquals("SS [Local @ survival] Alice » hello", plain(spyReceived.get()));
        assertNull(remoteReceived.get());
        assertEquals(0, remoteChannelChecks.get());

        states.setPreference(localViewer.getUniqueId(), "channel-local", false).toCompletableFuture().join();
        localReceived.set(null);
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "local", "Local", "local", ChannelScope.SERVER,
                UUID.randomUUID(), "Alice", "survival", "", "", "muted", Set.of(), null, Set.of()));
        assertNull(localReceived.get());
        assertTrue(plain(spyReceived.get()).contains("muted"));
    }

    @Test
    void onlyDeliveredDirectCopiesUpdateReplyTargetsAndSpiesUseTheirOwnFormat() {
        AtomicReference<Component> recipientReceived = new AtomicReference<>();
        AtomicReference<Component> spyReceived = new AtomicReference<>();
        UUID senderId = UUID.randomUUID();
        Player sender = playerOnServer(senderId, "survival", new AtomicReference<>());
        UUID recipientId = UUID.randomUUID();
        Player recipient = playerOnServer(recipientId, "survival", recipientReceived);
        Player spy = playerOnServer(UUID.randomUUID(), "lobby", spyReceived);
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> method.getName().equals("getPlayer")
                        ? Optional.of(arguments[0].equals(recipientId) ? recipient : arguments[0].equals(senderId) ? sender : spy)
                        : defaultValue(method.getReturnType()));
        ChannelRegistry channels = new ChannelRegistry(List.of(new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL, "send", "receive", "bypass", List.of(), "<message>")));
        PlayerStateService states = new PlayerStateService(new InMemorySocialRepository(), channels, "global");
        for (Player player : List.of(sender, recipient, spy)) {
            states.activate(player.getUniqueId());
            states.load(player.getUniqueId()).toCompletableFuture().join();
        }
        SocialSpyService spies = new SocialSpyService();
        spies.set(spy.getUniqueId(), true);
        AppConfig config = new AppConfig();
        config.mentions.enabled = false;
        VelocityDeliveryService delivery = new VelocityDeliveryService(
                proxy, channels, (player, permission) -> permission.equals(Permissions.command("socialspy")),
                config.formats, config.notifications, config.mentions, config.itemLinks, config.coordinates,
                new PlayerFormattingService(), states, spies, 50, Duration.ofSeconds(30), null);
        var notices = new ArrayList<UUID>();
        delivery.onPrivateNotice((id, from, text) -> {
            assertEquals(senderId, from);
            assertTrue(text.contains("psst"));
            notices.add(id);
        });
        spies.set(recipientId, true);
        var conversations = delivery.conversations();
        java.util.function.Supplier<ApprovedMessage> direct = () -> new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.DIRECT,
                recipientId.toString(), "Bob", "global", ChannelScope.GLOBAL,
                senderId, "Alice", "survival", "", "", "psst", Set.of(), null, Set.of(senderId, recipientId));

        states.directMessages(recipientId, false).toCompletableFuture().join();
        delivery.deliver(direct.get());
        assertNull(recipientReceived.get());
        assertTrue(conversations.partner(recipientId).isEmpty());
        states.directMessages(recipientId, true).toCompletableFuture().join();
        states.setIgnoring(recipientId, senderId, true).toCompletableFuture().join();
        delivery.deliver(direct.get());
        assertNull(recipientReceived.get());
        assertTrue(conversations.partner(recipientId).isEmpty());

        states.setIgnoring(recipientId, senderId, false).toCompletableFuture().join();
        ApprovedMessage message = direct.get();

        delivery.deliver(message);

        delivery.deliver(message);
        assertEquals(List.of(recipientId), notices);
        var alerts = new ArrayList<ApprovedMessage>();
        delivery.onAlert(alerts::add);
        var alert = new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.ALERT,
                "alert", "Alert", "alert", ChannelScope.GLOBAL, senderId, "Alice", "survival",
                "", "", "show 0 blue bar Test", Set.of(), null, Set.of());
        delivery.deliver(alert);
        delivery.deliver(alert);
        assertEquals(List.of(alert), alerts);
        assertEquals(Optional.of(senderId), conversations.partner(recipientId));
        assertEquals(Optional.of(recipientId), conversations.partner(senderId));
        assertTrue(conversations.partner(spy.getUniqueId()).isEmpty());
        assertEquals("[You ← Alice] » psst", plain(recipientReceived.get()));
        assertEquals("SS [Alice → Bob] » psst", plain(spyReceived.get()));
        assertTrue(delivery.placeholderTemplates(message).contains(config.formats.socialSpyDirect));
        assertFalse(delivery.placeholderTemplates(message).contains(config.formats.socialSpy));
    }

    @Test
    void serverChatClearBlanksOnlyTheSenderServerAndSparesBypassViewers() {
        List<Component> cleared = new ArrayList<>();
        List<Component> bypassing = new ArrayList<>();
        List<Component> remote = new ArrayList<>();
        Player clearedViewer = recordingPlayer("survival", cleared);
        Player bypassViewer = recordingPlayer("survival", bypassing);
        Player remoteViewer = recordingPlayer("lobby", remote);
        List<Player> players = List.of(clearedViewer, bypassViewer, remoteViewer);
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> method.getName().equals("getAllPlayers")
                        ? players : defaultValue(method.getReturnType()));
        ChannelRegistry channels = new ChannelRegistry(List.of(new ChannelDefinition(
                "local", "Local", ChannelScope.SERVER, "send", "receive", "bypass", List.of(), "<message>")));
        AppConfig config = new AppConfig();
        VelocityDeliveryService delivery = new VelocityDeliveryService(
                proxy, channels, (player, permission) -> player == bypassViewer
                        && permission.equals(Permissions.BYPASS_CHAT_CLEAR),
                config.formats, config.notifications, config.mentions, config.itemLinks, config.coordinates,
                new PlayerFormattingService(), null, null, 3, Duration.ofSeconds(30), null);

        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHAT_CLEAR,
                "chat_clear:local", "Local", "local", ChannelScope.SERVER,
                UUID.randomUUID(), "Alice", "survival", "[Admin] ", "", "",
                Set.of(), null, Set.of()));

        assertEquals(List.of("", "", "", "Local chat was cleared by [Admin] Alice."),
                cleared.stream().map(VelocityDeliveryServiceTest::plain).toList());
        assertEquals(List.of("Local chat was cleared by [Admin] Alice."),
                bypassing.stream().map(VelocityDeliveryServiceTest::plain).toList());
        assertTrue(remote.isEmpty());
    }

    @Test
    void groupMutesDoNotLeakThroughSpyAndFormerMembersMissDelayedChat() {
        var received = new AtomicReference<Component>();
        UUID owner = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        Player viewer = playerOnServer(recipient, "lobby", received);
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> method.getName().equals("getPlayer")
                        ? Optional.of(viewer) : defaultValue(method.getReturnType()));
        ChannelRegistry channels = new ChannelRegistry(List.of(new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL, "send", "receive", "bypass", List.of(), "<message>")));
        var repository = new InMemorySocialRepository();
        var group = repository.createGroup(owner, "Builders", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        repository.joinGroup(recipient, "Builders", null, false, Instant.now()).toCompletableFuture().join();
        var states = new PlayerStateService(repository, channels, "global");
        states.activate(recipient);
        states.load(recipient).toCompletableFuture().join();
        var spies = new SocialSpyService();
        spies.set(recipient, true);
        states.setPreference(recipient, "group-" + group.id(), false).toCompletableFuture().join();
        AppConfig config = new AppConfig();
        var delivery = new VelocityDeliveryService(proxy, channels, (player, permission) -> true,
                config.formats, config.notifications, config.mentions, config.itemLinks, config.coordinates,
                new PlayerFormattingService(), states, spies, 50, Duration.ofSeconds(30), null);

        Runnable send = () -> delivery.deliver(new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.GROUP,
                group.id().toString(), group.name(), "group", ChannelScope.GLOBAL, owner,
                "Alice", "lobby", "", "", "private chat", Set.of(), null, Set.of(recipient)));
        send.run();
        assertNull(received.get());
        states.setPreference(recipient, "group-" + group.id(), true).toCompletableFuture().join();
        send.run();
        assertTrue(plain(received.getAndSet(null)).contains("private chat"));
        states.clearGroupMembership(recipient, group.id()).toCompletableFuture().join();
        send.run();
        assertNull(received.get());
    }

    @Test
    void actionUsesMeFormatWithoutChangingItsExistingRouteKind() {
        ChannelDefinition global = new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "send", "receive", "bypass", List.of("g"), "channel format");
        ChannelRegistry channels = new ChannelRegistry(List.of(global));
        AppConfig.Formats formats = new AppConfig.Formats();
        formats.me = "action format";
        ApprovedMessage message = new ApprovedMessage(
                UUID.randomUUID(), Instant.parse("2026-07-20T12:00:00Z"), RouteKind.CHANNEL,
                "global", "Global", "global", ChannelScope.GLOBAL,
                UUID.randomUUID(), "Alice", "alpha", "", "", "waves",
                Set.of(), null, Set.of()).asAction();

        String selected = VelocityDeliveryService.selectTemplate(
                message, UUID.randomUUID(), channels, formats);

        assertEquals(RouteKind.CHANNEL, message.routeKind());
        assertEquals("action format", selected);
        assertEquals("channel format", VelocityDeliveryService.selectTemplate(
                message.withFormatting(Set.of()), UUID.randomUUID(), channels, formats));
    }

    @Test
    void lifecycleMarkersSelectGlobalAndServerFormats() {
        ChannelDefinition global = new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "send", "receive", "bypass", List.of("g"), "channel format");
        ChannelRegistry channels = new ChannelRegistry(List.of(global));
        AppConfig.Formats formats = new AppConfig.Formats();
        formats.globalJoin = "global join format";
        formats.globalLeave = "global leave format";
        formats.join = "join format";
        formats.leave = "leave format";
        formats.serverSwitch = "server switch format";
        ApprovedMessage base = new ApprovedMessage(
                UUID.randomUUID(), Instant.parse("2026-07-20T12:00:00Z"), RouteKind.BROADCAST,
                "presence", "Presence", "broadcast", ChannelScope.GLOBAL,
                UUID.randomUUID(), "Alice", "lobby", "", "", "fallback",
                Set.of(), null, Set.of());

        assertEquals("global join format", VelocityDeliveryService.selectTemplate(
                base.asGlobalJoinMessage(), UUID.randomUUID(), channels, formats));
        assertEquals("global leave format", VelocityDeliveryService.selectTemplate(
                base.asGlobalLeaveMessage(), UUID.randomUUID(), channels, formats));
        assertEquals("join format", VelocityDeliveryService.selectTemplate(
                base.asJoinMessage(), UUID.randomUUID(), channels, formats));
        assertEquals("leave format", VelocityDeliveryService.selectTemplate(
                base.asLeaveMessage(), UUID.randomUUID(), channels, formats));
        assertEquals("server switch format", VelocityDeliveryService.selectTemplate(
                base.asJoinMessage().asServerSwitchMessage(),
                UUID.randomUUID(), channels, formats));
    }

    @Test
    void friendAlertsReplaceGeneralNoticesAndSkipServerTransfers(@TempDir Path directory) throws Exception {
        var local = new ArrayList<Component>();
        var remote = new ArrayList<Component>();
        Player here = recordingPlayer("lobby", local);
        Player there = recordingPlayer("survival", remote);
        var viewers = List.of(here, there);
        var proxy = (ProxyServer) Proxy.newProxyInstance(ProxyServer.class.getClassLoader(),
                new Class<?>[]{ProxyServer.class}, (ignored, method, args) -> method.getName().equals("getAllPlayers")
                        ? viewers : defaultValue(method.getReturnType()));
        var config = new ConfigLoader().load(directory);
        var channels = new ChannelRegistry(config.channelDefinitions());
        var repository = new InMemorySocialRepository();
        var states = new PlayerStateService(repository, channels, config.defaultChannel, true);
        UUID sender = UUID.randomUUID();
        for (Player player : viewers) {
            UUID id = player.getUniqueId();
            repository.friendship(sender, id, Friendship.REQUEST).toCompletableFuture().join();
            repository.friendship(id, sender, Friendship.ACCEPT).toCompletableFuture().join();
            states.activate(id);
            states.load(id).toCompletableFuture().join();
            assertFalse(states.enabled(id, Friendship.JOIN_ALERTS));
            states.setPreference(id, Friendship.JOIN_ALERTS, true).toCompletableFuture().join();
            states.setPreference(id, "leaves", false).toCompletableFuture().join();
        }
        states.setPreference(there.getUniqueId(), "joins", false).toCompletableFuture().join();
        states.setPreference(here.getUniqueId(), Friendship.LEAVE_ALERTS, true).toCompletableFuture().join();
        var delivery = new VelocityDeliveryService(proxy, channels, (player, permission) -> true,
                config.formats, config.notifications, config.mentions, config.itemLinks, config.coordinates,
                new PlayerFormattingService(), states, new SocialSpyService(), 50, Duration.ofSeconds(30),
                new ResponseService("", config.messages));
        java.util.function.Supplier<ApprovedMessage> event = () -> new ApprovedMessage(UUID.randomUUID(), Instant.now(),
                RouteKind.CHANNEL, "join", "join", "presence", ChannelScope.SERVER,
                sender, "Alex", "lobby", "", "", "fallback", Set.of(), null, Set.of());
        delivery.deliver(event.get().asGlobalJoinMessage());
        delivery.deliver(event.get().asJoinMessage().asLocalPresenceCopy());
        assertEquals(List.of("Your friend Alex joined the game."), local.stream().map(VelocityDeliveryServiceTest::plain).toList());
        assertEquals(local, remote);
        local.clear();
        remote.clear();
        delivery.deliver(event.get().asLeaveMessage());
        delivery.deliver(event.get().asJoinMessage().asServerSwitchMessage());
        assertTrue(local.isEmpty());
        assertTrue(remote.isEmpty());
        delivery.deliver(event.get().asGlobalLeaveMessage());
        delivery.deliver(event.get().asLeaveMessage().asLocalPresenceCopy());
        assertEquals(List.of("Your friend Alex left the game."), local.stream().map(VelocityDeliveryServiceTest::plain).toList());
        assertTrue(remote.isEmpty());

        // A different proxy can remove a friendship without updating the viewer's local preference cache.
        repository.friendship(sender, here.getUniqueId(), Friendship.REMOVE).toCompletableFuture().join();
        states.setIgnoring(there.getUniqueId(), sender, true).toCompletableFuture().join();
        local.clear();
        delivery.deliver(event.get().asGlobalJoinMessage());
        delivery.deliver(event.get().asJoinMessage().asLocalPresenceCopy());
        assertEquals(1, local.size());
        assertFalse(plain(local.getFirst()).contains("Your friend"));
        assertTrue(remote.isEmpty());
    }

    @Test
    void lifecycleFormatsRespectServerScopeWithoutDuplicateGlobalMessages() {
        UUID senderId = UUID.randomUUID();
        AtomicReference<Component> localReceived = new AtomicReference<>();
        AtomicReference<Component> remoteReceived = new AtomicReference<>();
        AtomicReference<Component> bypassReceived = new AtomicReference<>();
        AtomicReference<Component> joiningPlayerReceived = new AtomicReference<>();
        Player localViewer = playerOnServer(UUID.randomUUID(), "lobby", localReceived);
        Player remoteViewer = playerOnServer(UUID.randomUUID(), "survival", remoteReceived);
        Player bypassViewer = playerOnServer(
                UUID.randomUUID(), "lobby", bypassReceived, true);
        Player joiningPlayer = playerOnServer(senderId, "lobby", joiningPlayerReceived);
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> method.getName().equals("getAllPlayers")
                        ? List.of(localViewer, remoteViewer, bypassViewer, joiningPlayer)
                        : defaultValue(method.getReturnType()));
        ChannelDefinition global = new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "send", "receive", "bypass", List.of("g"), "channel format");
        ChannelRegistry channels = new ChannelRegistry(List.of(global));
        AppConfig.Formats formats = new AppConfig.Formats();
        formats.join = "<green><name> joined <server>: <message></green>";
        formats.globalJoin = "<aqua>Global: <name> joined <server></aqua>";
        AppConfig.Notifications notifications = new AppConfig.Notifications();
        notifications.globalJoin = true;
        VelocityDeliveryService delivery = new VelocityDeliveryService(
                proxy, channels, null, formats, notifications, new AppConfig.Mentions(),
                new AppConfig.ItemLinks(), new AppConfig.Coordinates(),
                new PlayerFormattingService(), new PlayerStateService(new InMemorySocialRepository(), channels, "global"), null, 50,
                Duration.ofSeconds(30), null);
        ApprovedMessage message = new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "join", "join", "presence", ChannelScope.SERVER,
                senderId, "<red>Alice</red>", "lobby",
                "", "", "fallback", Set.of(), null, Set.of()).asJoinMessage();

        delivery.deliver(message);

        assertEquals("<red>Alice</red> joined lobby: fallback",
                plain(localReceived.get()));
        assertNull(bypassReceived.get());
        assertNull(remoteReceived.get());
        assertNull(joiningPlayerReceived.get());

        localReceived.set(null);
        ApprovedMessage globalMessage = new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.BROADCAST,
                "global_join", "global_join", "presence", ChannelScope.GLOBAL,
                message.senderId(), message.senderName(), message.senderServerId(),
                "", "", "fallback", Set.of(), null, Set.of()).asGlobalJoinMessage();

        delivery.deliver(globalMessage);

        assertNull(localReceived.get());
        assertEquals("Global: <red>Alice</red> joined lobby",
                plain(bypassReceived.get()));
        assertEquals("Global: <red>Alice</red> joined lobby",
                plain(remoteReceived.get()));
        assertNull(joiningPlayerReceived.get());

        notifications.localJoin = false;
        localReceived.set(null);
        remoteReceived.set(null);
        bypassReceived.set(null);
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.BROADCAST,
                "global_join", "global_join", "presence", ChannelScope.GLOBAL,
                message.senderId(), message.senderName(), message.senderServerId(),
                "", "", "fallback", Set.of(), null, Set.of()).asGlobalJoinMessage());

        assertEquals("Global: <red>Alice</red> joined lobby",
                plain(localReceived.get()));
        assertEquals("Global: <red>Alice</red> joined lobby",
                plain(remoteReceived.get()));
        assertEquals("Global: <red>Alice</red> joined lobby",
                plain(bypassReceived.get()));
        assertNull(joiningPlayerReceived.get());

        localReceived.set(null);
        remoteReceived.set(null);
        bypassReceived.set(null);
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "join", "join", "presence", ChannelScope.SERVER,
                senderId, "Alice", "lobby", "", "", "fallback",
                Set.of(), null, Set.of()).asJoinMessage());

        assertNull(localReceived.get());
        assertNull(remoteReceived.get());
        assertNull(bypassReceived.get());

        notifications.localJoin = true;
        notifications.globalJoin = false;
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.BROADCAST,
                "global_join", "global_join", "presence", ChannelScope.GLOBAL,
                senderId, "Alice", "lobby", "", "", "fallback",
                Set.of(), null, Set.of()).asGlobalJoinMessage());

        assertNull(localReceived.get());
        assertNull(remoteReceived.get());
        assertEquals("Global: Alice joined lobby", plain(bypassReceived.get()));

        formats.leave = "<green><name> left <server></green>";
        formats.globalLeave = "<aqua>Global: <name> left <server></aqua>";
        notifications.localLeave = true;
        notifications.globalLeave = true;
        localReceived.set(null);
        remoteReceived.set(null);
        bypassReceived.set(null);
        UUID leavingPlayerId = UUID.randomUUID();
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "leave", "leave", "presence", ChannelScope.SERVER,
                leavingPlayerId, "Bob", "lobby", "", "", "fallback",
                Set.of(), null, Set.of()).asLeaveMessage());

        assertEquals("Bob left lobby", plain(localReceived.get()));
        assertNull(remoteReceived.get());
        assertNull(bypassReceived.get());

        localReceived.set(null);
        remoteReceived.set(null);
        bypassReceived.set(null);
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.BROADCAST,
                "global_leave", "global_leave", "presence", ChannelScope.GLOBAL,
                leavingPlayerId, "Bob", "lobby", "", "", "fallback",
                Set.of(), null, Set.of()).asGlobalLeaveMessage());

        assertNull(localReceived.get());
        assertEquals("Global: Bob left lobby", plain(remoteReceived.get()));
        assertEquals("Global: Bob left lobby", plain(bypassReceived.get()));

        // A player who vanishes is announced as leaving but stays online and does not see their own notice.
        localReceived.set(null);
        remoteReceived.set(null);
        joiningPlayerReceived.set(null);
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "leave", "leave", "presence", ChannelScope.SERVER,
                senderId, "Alice", "lobby", "", "", "fallback",
                Set.of(), null, Set.of()).asLeaveMessage());
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.BROADCAST,
                "global_leave", "global_leave", "presence", ChannelScope.GLOBAL,
                senderId, "Alice", "lobby", "", "", "fallback",
                Set.of(), null, Set.of()).asGlobalLeaveMessage());

        assertEquals("Alice left lobby", plain(localReceived.get()));
        assertEquals("Global: Alice left lobby", plain(remoteReceived.get()));
        assertNull(joiningPlayerReceived.get());

        notifications.localLeave = false;
        localReceived.set(null);
        remoteReceived.set(null);
        bypassReceived.set(null);
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.BROADCAST,
                "global_leave", "global_leave", "presence", ChannelScope.GLOBAL,
                leavingPlayerId, "Bob", "lobby", "", "", "fallback",
                Set.of(), null, Set.of()).asGlobalLeaveMessage());

        assertEquals("Global: Bob left lobby", plain(localReceived.get()));
        assertEquals("Global: Bob left lobby", plain(remoteReceived.get()));
        assertEquals("Global: Bob left lobby", plain(bypassReceived.get()));

        notifications.localLeave = true;
        notifications.globalLeave = false;
        localReceived.set(null);
        remoteReceived.set(null);
        bypassReceived.set(null);
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.BROADCAST,
                "global_leave", "global_leave", "presence", ChannelScope.GLOBAL,
                leavingPlayerId, "Bob", "lobby", "", "", "fallback",
                Set.of(), null, Set.of()).asGlobalLeaveMessage());

        assertNull(localReceived.get());
        assertNull(remoteReceived.get());
        assertEquals("Global: Bob left lobby", plain(bypassReceived.get()));
    }

    @Test
    void serverSwitchSummaryIsPermissionOnlyWhileOrdinaryNoticesStayLocal() {
        UUID switchingPlayerId = UUID.randomUUID();
        AtomicReference<Component> oldServerReceived = new AtomicReference<>();
        AtomicReference<Component> newServerReceived = new AtomicReference<>();
        AtomicReference<Component> unrelatedReceived = new AtomicReference<>();
        AtomicReference<Component> permittedReceived = new AtomicReference<>();
        AtomicReference<Component> switchingPlayerReceived = new AtomicReference<>();
        Player oldServerViewer = playerOnServer(
                UUID.randomUUID(), "lobby", oldServerReceived);
        Player newServerViewer = playerOnServer(
                UUID.randomUUID(), "survival", newServerReceived);
        Player unrelatedViewer = playerOnServer(
                UUID.randomUUID(), "minigames", unrelatedReceived);
        Player permittedViewer = playerOnServer(
                UUID.randomUUID(), "minigames", permittedReceived, true);
        Player switchingPlayer = playerOnServer(
                switchingPlayerId, "survival", switchingPlayerReceived, true);
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> method.getName().equals("getAllPlayers")
                        ? List.of(oldServerViewer, newServerViewer, unrelatedViewer,
                        permittedViewer, switchingPlayer)
                        : defaultValue(method.getReturnType()));
        ChannelDefinition global = new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "send", "receive", "bypass", List.of("g"), "channel format");
        ChannelRegistry channels = new ChannelRegistry(List.of(global));
        AppConfig.Formats formats = new AppConfig.Formats();
        formats.join = "<green><name> joined <server></green>";
        formats.leave = "<green><name> left <server></green>";
        formats.serverSwitch = "<yellow><user> left <old_server> and joined <new_server></yellow>";
        AppConfig.Notifications notifications = new AppConfig.Notifications();
        VelocityDeliveryService delivery = new VelocityDeliveryService(
                proxy, channels, null, formats, notifications, new AppConfig.Mentions(),
                new AppConfig.ItemLinks(), new AppConfig.Coordinates(),
                new PlayerFormattingService(), new PlayerStateService(new InMemorySocialRepository(), channels, "global"), null, 50,
                Duration.ofSeconds(30), null);

        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "leave", "leave", "presence", ChannelScope.SERVER,
                switchingPlayerId, "Bob", "lobby", "", "", "fallback",
                Set.of(), null, Set.of()).asLeaveMessage());

        assertEquals("Bob left lobby", plain(oldServerReceived.get()));
        assertNull(newServerReceived.get());
        assertNull(unrelatedReceived.get());
        assertNull(permittedReceived.get());
        assertNull(switchingPlayerReceived.get());

        oldServerReceived.set(null);
        newServerReceived.set(null);
        unrelatedReceived.set(null);
        permittedReceived.set(null);
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "join", "join", "presence", ChannelScope.SERVER,
                switchingPlayerId, "Bob", "survival", "", "", "fallback",
                Set.of(), null, Set.of()).asJoinMessage());

        assertNull(oldServerReceived.get());
        assertEquals("Bob joined survival", plain(newServerReceived.get()));
        assertNull(unrelatedReceived.get());
        assertNull(permittedReceived.get());
        assertNull(switchingPlayerReceived.get());

        oldServerReceived.set(null);
        newServerReceived.set(null);
        unrelatedReceived.set(null);
        permittedReceived.set(null);
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "lobby", "survival", "presence", ChannelScope.SERVER,
                switchingPlayerId, "Bob", "", "", "",
                "Bob left lobby and joined survival.", Set.of(), null, Set.of())
                .asJoinMessage()
                .asServerSwitchMessage());

        assertNull(oldServerReceived.get());
        assertNull(newServerReceived.get());
        assertNull(unrelatedReceived.get());
        assertEquals("Bob left lobby and joined survival", plain(permittedReceived.get()));
        assertNull(switchingPlayerReceived.get());

        notifications.localJoin = false;
        newServerReceived.set(null);
        permittedReceived.set(null);
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "join", "join", "presence", ChannelScope.SERVER,
                switchingPlayerId, "Bob", "survival", "", "", "fallback",
                Set.of(), null, Set.of()).asJoinMessage());

        assertNull(newServerReceived.get());
        assertNull(permittedReceived.get());
        assertNull(switchingPlayerReceived.get());
    }

    @Test
    void coordinatePlaceholdersRenderInBroadcastsWithConfiguredFormat() {
        AtomicReference<Component> received = new AtomicReference<>();
        Player viewer = playerOnServer(UUID.randomUUID(), "beta", received);
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> method.getName().equals("getAllPlayers")
                        ? List.of(viewer)
                        : defaultValue(method.getReturnType()));
        ChannelRegistry channels = new ChannelRegistry(List.of(new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "send", "receive", "bypass", List.of("g"), "<message>")));
        AppConfig.Formats formats = new AppConfig.Formats();
        formats.broadcast = "<message>";
        AppConfig.Mentions mentions = new AppConfig.Mentions();
        mentions.enabled = false;
        AppConfig.Coordinates coordinateConfig = new AppConfig.Coordinates();
        coordinateConfig.format = "<gold><world> <x>/<y>/<z> on <server></gold>";
        VelocityDeliveryService delivery = new VelocityDeliveryService(
                proxy, channels, null, formats, new AppConfig.Notifications(), mentions,
                new AppConfig.ItemLinks(), coordinateConfig, new PlayerFormattingService(),
                null, null, 50, Duration.ofSeconds(30), null);
        ApprovedMessage message = new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.BROADCAST,
                "broadcast", "Broadcast", "broadcast", ChannelScope.GLOBAL,
                UUID.randomUUID(), "Alice", "alpha", "", "",
                "Meet at [coords] or <coords>", Set.of(), null, Set.of())
                .withCoordinates(new Coordinates(-12, 64, 345, "minecraft:overworld"));

        delivery.deliver(message);

        assertEquals("Meet at minecraft:overworld -12/64/345 on alpha or "
                + "minecraft:overworld -12/64/345 on alpha", plain(received.get()));
    }

    @Test
    void serverBroadcastReachesOnlyTargetServersAndNamesEachViewersServer() {
        AtomicReference<Component> alpha = new AtomicReference<>();
        AtomicReference<Component> beta = new AtomicReference<>();
        AtomicReference<Component> gamma = new AtomicReference<>();
        List<Player> players = List.of(
                playerOnServer(UUID.randomUUID(), "alpha", alpha),
                playerOnServer(UUID.randomUUID(), "beta", beta),
                playerOnServer(UUID.randomUUID(), "gamma", gamma));
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> method.getName().equals("getAllPlayers")
                        ? players : defaultValue(method.getReturnType()));
        AppConfig.Formats formats = new AppConfig.Formats();
        formats.broadcast = "[<target_server>] <message> from <server>";
        AppConfig.Mentions mentions = new AppConfig.Mentions();
        mentions.enabled = false;
        VelocityDeliveryService delivery = new VelocityDeliveryService(
                proxy, new ChannelRegistry(List.of(new ChannelDefinition(
                        "global", "Global", ChannelScope.GLOBAL,
                        "send", "receive", "bypass", List.of("g"), "<message>"))), null, formats, new AppConfig.Notifications(), mentions,
                new AppConfig.ItemLinks(), new AppConfig.Coordinates(), new PlayerFormattingService(),
                null, null, 50, Duration.ofSeconds(30), null);
        ApprovedMessage message = new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.SERVER_BROADCAST,
                "alpha,gamma", "Broadcast", "broadcast", ChannelScope.SERVER,
                UUID.randomUUID(), "Console", "proxy", "", "", "Restarting soon", Set.of(), null, Set.of());

        assertEquals("[<target_server>] <message> from <server>",
                VelocityDeliveryService.selectTemplate(message, UUID.randomUUID(), null, formats));
        delivery.deliver(message);

        assertEquals("[alpha] Restarting soon from proxy", plain(alpha.get()));
        assertNull(beta.get());
        assertEquals("[gamma] Restarting soon from proxy", plain(gamma.get()));
    }

    @Test
    void networkBroadcastLeavesTargetServerEmpty() {
        AtomicReference<Component> received = new AtomicReference<>();
        Player viewer = playerOnServer(UUID.randomUUID(), "alpha", received);
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> method.getName().equals("getAllPlayers")
                        ? List.of(viewer) : defaultValue(method.getReturnType()));
        AppConfig.Formats formats = new AppConfig.Formats();
        formats.broadcast = "[<target_server>] <message>";
        AppConfig.Mentions mentions = new AppConfig.Mentions();
        mentions.enabled = false;
        VelocityDeliveryService delivery = new VelocityDeliveryService(
                proxy, new ChannelRegistry(List.of(new ChannelDefinition(
                        "global", "Global", ChannelScope.GLOBAL,
                        "send", "receive", "bypass", List.of("g"), "<message>"))), null, formats, new AppConfig.Notifications(), mentions,
                new AppConfig.ItemLinks(), new AppConfig.Coordinates(), new PlayerFormattingService(),
                null, null, 50, Duration.ofSeconds(30), null);

        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.BROADCAST,
                "broadcast", "Broadcast", "broadcast", ChannelScope.GLOBAL,
                UUID.randomUUID(), "Console", "proxy", "", "", "Hello", Set.of(), null, Set.of()));

        assertEquals("[] Hello", plain(received.get()));
    }

    @Test
    void mentionSoundAndHighlightAreIndependent() {
        var sender = new MentionViewer("Sam");
        var viewer = new MentionViewer("Alex");
        AppConfig config = new AppConfig();
        config.utilities.preferencesOff = List.of("sounds");
        deliverBroadcast(config, sender, "hi @Alex", viewer);
        assertEquals(0, viewer.sounds().get());
        assertTrue(MiniMessage.miniMessage().serialize(viewer.received().get()).contains("<gold>"));
        config.utilities.preferencesOff = List.of("highlights");
        deliverBroadcast(config, sender, "hi @Alex", viewer);
        assertEquals(1, viewer.sounds().get());
        assertFalse(MiniMessage.miniMessage().serialize(viewer.received().get()).contains("<gold>"));
    }

    private static void deliverBroadcast(MentionViewer sender, String content, MentionViewer... viewers) {
        deliverBroadcast(new AppConfig(), sender, content, viewers);
    }

    private static void deliverBroadcast(
            AppConfig config, MentionViewer sender, String content, MentionViewer... viewers
    ) {
        List<Player> players = Arrays.stream(viewers).map(MentionViewer::player).toList();
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> method.getName().equals("getAllPlayers")
                        ? players : defaultValue(method.getReturnType()));
        config.formats.broadcast = "<gray><message></gray>";
        config.mentions.highlightFormat = "<gold><mention></gold>";
        ChannelRegistry channels = new ChannelRegistry(List.of(new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "send", "receive", "bypass", List.of("g"), "<message>")));
        var states = new PlayerStateService(new InMemorySocialRepository(), channels, "global");
        states.configurePreferences(Set.copyOf(config.utilities.preferencesOff), ignored -> {});
        VelocityDeliveryService delivery = new VelocityDeliveryService(
                proxy, channels, null, config.formats, config.notifications,
                config.mentions, config.itemLinks, config.coordinates, new PlayerFormattingService(),
                states, null, 50, Duration.ofSeconds(30), null);
        delivery.deliver(new ApprovedMessage(
                UUID.randomUUID(), Instant.now(), RouteKind.BROADCAST,
                "broadcast", "Broadcast", "broadcast", ChannelScope.GLOBAL,
                sender.id(), sender.username(), "survival", "", "", content, Set.of(), null, Set.of()));
    }

    private record MentionViewer(String username, UUID id, AtomicReference<Component> received, AtomicInteger sounds) {
        private MentionViewer(String username) {
            this(username, UUID.randomUUID(), new AtomicReference<>(), new AtomicInteger());
        }

        private Player player() {
            return (Player) Proxy.newProxyInstance(
                    Player.class.getClassLoader(), new Class<?>[]{Player.class},
                    (ignored, method, arguments) -> switch (method.getName()) {
                        case "getUniqueId" -> id;
                        case "getUsername" -> username;
                        case "sendMessage" -> {
                            received.set((Component) arguments[0]);
                            yield null;
                        }
                        case "playSound" -> {
                            if (arguments[0] instanceof Sound) {
                                sounds.incrementAndGet();
                            }
                            yield null;
                        }
                        default -> defaultValue(method.getReturnType());
                    });
        }
    }

    private static Player playerOnServer(
            UUID playerId,
            String serverName,
            AtomicReference<Component> received
    ) {
        return playerOnServer(playerId, serverName, received, false);
    }

    private static Player playerOnServer(
            UUID playerId,
            String serverName,
            AtomicReference<Component> received,
            boolean globalPlayerNotifications
    ) {
        ServerInfo serverInfo = new ServerInfo(
                serverName, new InetSocketAddress("127.0.0.1", 25565));
        ServerConnection connection = (ServerConnection) Proxy.newProxyInstance(
                ServerConnection.class.getClassLoader(), new Class<?>[]{ServerConnection.class},
                (ignored, method, arguments) -> method.getName().equals("getServerInfo")
                        ? serverInfo
                        : defaultValue(method.getReturnType()));
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (ignored, method, arguments) -> switch (method.getName()) {
                    case "getUniqueId" -> playerId;
                    case "getCurrentServer" -> Optional.of(connection);
                    case "hasPermission" -> globalPlayerNotifications
                            && arguments != null
                            && Permissions.BYPASS_GLOBAL_PLAYER_NOTIFICATIONS
                            .equals(arguments[0]);
                    case "sendMessage" -> {
                        if (arguments != null) {
                            for (Object argument : arguments) {
                                if (argument instanceof Component component) {
                                    received.set(component);
                                }
                            }
                        }
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Player recordingPlayer(String serverName, List<Component> received) {
        ServerInfo serverInfo = new ServerInfo(serverName, new InetSocketAddress("127.0.0.1", 25565));
        ServerConnection connection = (ServerConnection) Proxy.newProxyInstance(
                ServerConnection.class.getClassLoader(), new Class<?>[]{ServerConnection.class},
                (ignored, method, arguments) -> method.getName().equals("getServerInfo")
                        ? serverInfo : defaultValue(method.getReturnType()));
        UUID playerId = UUID.randomUUID();
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (ignored, method, arguments) -> switch (method.getName()) {
                    case "isActive" -> true;
                    case "getUniqueId" -> playerId;
                    case "getCurrentServer" -> Optional.of(connection);
                    case "sendMessage" -> {
                        if (arguments != null && arguments[0] instanceof Component component) {
                            received.add(component);
                        }
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return '\0';
        }
        return 0;
    }
}
