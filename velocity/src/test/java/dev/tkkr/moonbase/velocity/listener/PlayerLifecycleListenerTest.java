package dev.tkkr.moonbase.velocity.listener;

import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import dev.tkkr.moonbase.core.model.AccessDecision;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.ChatPolicy;
import dev.tkkr.moonbase.core.service.ChatRouter;
import dev.tkkr.moonbase.core.service.InMemorySocialRepository;
import dev.tkkr.moonbase.core.service.MessageTransport;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.service.NetworkMessageService;
import dev.tkkr.moonbase.velocity.service.VelocityChatService;
import dev.tkkr.moonbase.velocity.state.ConversationTracker;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.velocity.state.SocialSpyService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerLifecycleListenerTest {
    @Test
    void serverSwitchPublishesLocalMessagesAndPermissionSummary() {
        CapturingTransport transport = new CapturingTransport();
        NetworkMessageService messages = new NetworkMessageService(transport, null, null, null, null);
        PlayerLifecycleListener listener = new PlayerLifecycleListener(
                null, null, null, null, null, null, null, messages, null);
        Player player = playerOnServer("beta");

        listener.onServerPostConnect(new ServerPostConnectEvent(
                player, registeredServer("alpha")));

        assertEquals(3, transport.published.size());
        ApprovedMessage leave = transport.published.get(0);
        ApprovedMessage join = transport.published.get(1);
        ApprovedMessage summary = transport.published.get(2);
        assertTrue(leave.hasLeaveMarker());
        assertEquals("alpha", leave.senderServerId());
        assertTrue(join.hasJoinMarker());
        assertEquals("beta", join.senderServerId());
        assertTrue(summary.hasServerSwitchMarker());
        assertEquals("alpha", summary.routeId());
        assertEquals("beta", summary.routeDisplayName());
    }

    @Test
    void socialSpyDefaultAppliesOnEachJoinAndRespectsManualToggleDuringTheSession() {
        UUID playerId = UUID.randomUUID();
        Player firstSession = playerOnServer(playerId, "Moderator", "alpha",
                Permissions.SOCIAL_SPY_DEFAULT, Permissions.command("socialspy"));
        AtomicReference<Player> currentPlayer = new AtomicReference<>(firstSession);
        LifecycleFixture fixture = lifecycleFixture(proxyWithPlayer(currentPlayer::get));
        ServerPostConnectEvent firstConnect = new ServerPostConnectEvent(firstSession, null);

        fixture.listener.onServerPostConnect(firstConnect);
        assertTrue(fixture.spies.enabled(playerId));

        fixture.spies.set(playerId, false);
        fixture.listener.onServerPostConnect(firstConnect);
        fixture.listener.onServerPostConnect(new ServerPostConnectEvent(
                firstSession, registeredServer("previous")));
        assertFalse(fixture.spies.enabled(playerId));

        Player nextSession = playerOnServer(playerId, "Moderator", "beta",
                Permissions.SOCIAL_SPY_DEFAULT, Permissions.command("socialspy"));
        currentPlayer.set(nextSession);
        fixture.listener.onServerPostConnect(new ServerPostConnectEvent(nextSession, null));
        assertTrue(fixture.spies.enabled(playerId));
    }

    @ParameterizedTest
    @ValueSource(strings = {Permissions.SOCIAL_SPY_DEFAULT, "moonbase.command.socialspy"})
    void socialSpyStartsDisabledIfEitherPermissionIsMissing(String grantedPermission) {
        Player player = playerOnServer(UUID.randomUUID(), "Player", "alpha", grantedPermission);
        LifecycleFixture fixture = lifecycleFixture(proxyWithPlayer(() -> player));
        fixture.spies.set(player.getUniqueId(), true);

        fixture.listener.onServerPostConnect(new ServerPostConnectEvent(player, null));

        assertFalse(fixture.spies.enabled(player.getUniqueId()));
    }

    @Test
    void replacedConnectionDisconnectDoesNotClearTheCurrentPlayersState() {
        UUID playerId = UUID.randomUUID();
        UUID conversationPartner = UUID.randomUUID();
        Player oldPlayer = playerOnServer(playerId, "Player", "alpha");
        Player currentPlayer = playerOnServer(playerId, "Player", "beta");
        AtomicReference<Player> activePlayer = new AtomicReference<>(oldPlayer);
        LifecycleFixture fixture = lifecycleFixture(proxyWithPlayer(activePlayer::get));
        fixture.listener.onServerPostConnect(new ServerPostConnectEvent(oldPlayer, null));
        activePlayer.set(currentPlayer);
        fixture.listener.onServerPostConnect(new ServerPostConnectEvent(currentPlayer, null));
        fixture.states.activate(playerId);
        fixture.states.load(playerId).toCompletableFuture().join();
        fixture.conversations.delivered(playerId, conversationPartner, Set.of(playerId, conversationPartner));
        fixture.spies.set(playerId, true);
        fixture.transport.published.clear();

        fixture.listener.onServerPostConnect(new ServerPostConnectEvent(oldPlayer, null));
        fixture.listener.onDisconnect(new DisconnectEvent(
                oldPlayer, DisconnectEvent.LoginStatus.CONFLICTING_LOGIN));

        assertTrue(fixture.states.isLoaded(playerId));
        assertEquals(Optional.of(conversationPartner), fixture.conversations.partner(playerId));
        assertTrue(fixture.spies.enabled(playerId));
        assertTrue(fixture.transport.published.isEmpty());
    }

    @Test
    void currentConnectionDisconnectStillClearsPlayerState() {
        UUID playerId = UUID.randomUUID();
        UUID conversationPartner = UUID.randomUUID();
        Player player = playerOnServer(playerId, "Player", "alpha");
        AtomicReference<Player> currentPlayer = new AtomicReference<>(player);
        LifecycleFixture fixture = lifecycleFixture(proxyWithPlayer(currentPlayer::get));
        fixture.listener.onServerPostConnect(new ServerPostConnectEvent(player, null));
        fixture.states.activate(playerId);
        fixture.states.load(playerId).toCompletableFuture().join();
        fixture.conversations.delivered(playerId, conversationPartner, Set.of(playerId, conversationPartner));
        fixture.spies.set(playerId, true);
        fixture.transport.published.clear();

        currentPlayer.set(null);
        fixture.listener.onDisconnect(new DisconnectEvent(
                player, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN));

        assertFalse(fixture.states.isLoaded(playerId));
        assertTrue(fixture.conversations.partner(playerId).isEmpty());
        assertFalse(fixture.spies.enabled(playerId));
        assertEquals(2, fixture.transport.published.size());
        assertTrue(fixture.transport.published.stream().anyMatch(ApprovedMessage::hasGlobalLeaveMarker));
        assertTrue(fixture.transport.published.stream().anyMatch(ApprovedMessage::hasLeaveMarker));
    }

    @Test
    void vanishAnnouncesLeaveAndUnvanishAnnouncesJoinOnTheCurrentServer() {
        Player player = playerOnServer(UUID.randomUUID(), "Moderator", "alpha");
        LifecycleFixture fixture = lifecycleFixture(proxyWithPlayer(() -> player));
        fixture.listener.onServerPostConnect(new ServerPostConnectEvent(player, null));
        fixture.transport.published.clear();

        fixture.listener.visibilityChanged(player, true);

        assertEquals(2, fixture.transport.published.size());
        assertTrue(fixture.transport.published.stream().anyMatch(ApprovedMessage::hasGlobalLeaveMarker));
        assertTrue(fixture.transport.published.stream().allMatch(message -> message.hasLeaveMarker()
                ? message.senderServerId().equals("alpha") : message.hasGlobalLeaveMarker()));
        fixture.transport.published.clear();

        fixture.listener.visibilityChanged(player, false);

        assertEquals(List.of("join alpha", "leave alpha", "join alpha"), fixture.transport.presence);
        assertEquals(2, fixture.transport.published.size());
        assertTrue(fixture.transport.published.stream().anyMatch(ApprovedMessage::hasGlobalJoinMarker));
        assertTrue(fixture.transport.published.stream().anyMatch(message -> message.hasJoinMarker()
                && message.senderServerId().equals("alpha")));
    }

    @Test
    void playerWhoJoinsVanishedIsNotAnnouncedAndDoesNotLeaveVisibly() {
        Player player = playerOnServer(UUID.randomUUID(), "Moderator", "alpha");
        AtomicReference<Player> currentPlayer = new AtomicReference<>(player);
        LifecycleFixture fixture = lifecycleFixture(proxyWithPlayer(currentPlayer::get), ignored -> true);

        fixture.listener.onServerPostConnect(new ServerPostConnectEvent(player, null));
        currentPlayer.set(null);
        fixture.listener.onDisconnect(new DisconnectEvent(player, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN));

        assertTrue(fixture.transport.published.isEmpty());
        assertTrue(fixture.transport.presence.isEmpty());
    }

    @Test
    void visibilityChangeIsIgnoredBeforeThePlayerReachesAServer() {
        Player player = playerOnServer(UUID.randomUUID(), "Moderator", "alpha");
        LifecycleFixture fixture = lifecycleFixture(proxyWithPlayer(() -> player));

        fixture.listener.visibilityChanged(player, true);

        assertTrue(fixture.transport.published.isEmpty());
    }

    private static Player playerOnServer(String serverName) {
        return playerOnServer(UUID.randomUUID(), "Switcher", serverName);
    }

    private static Player playerOnServer(UUID playerId, String username, String serverName,
                                         String... permissions) {
        Set<String> grantedPermissions = Set.of(permissions);
        ServerConnection connection = (ServerConnection) Proxy.newProxyInstance(
                ServerConnection.class.getClassLoader(), new Class<?>[]{ServerConnection.class},
                (ignored, method, arguments) -> method.getName().equals("getServerInfo")
                        ? serverInfo(serverName)
                        : defaultValue(method.getReturnType()));
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (ignored, method, arguments) -> switch (method.getName()) {
                    case "getUniqueId" -> playerId;
                    case "getUsername" -> username;
                    case "getCurrentServer" -> Optional.of(connection);
                    case "hasPermission" -> grantedPermissions.contains(arguments[0]);
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static ProxyServer proxyWithPlayer(Supplier<Player> activePlayer) {
        return (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(), new Class<?>[]{ProxyServer.class},
                (ignored, method, arguments) -> {
                    if (method.getName().equals("getPlayer")
                            && arguments != null
                            && arguments.length == 1
                            && arguments[0] instanceof UUID playerId) {
                        Player currentPlayer = activePlayer.get();
                        return currentPlayer != null && currentPlayer.getUniqueId().equals(playerId)
                                ? Optional.of(currentPlayer)
                                : Optional.empty();
                    }
                    return defaultValue(method.getReturnType());
                });
    }

    private static LifecycleFixture lifecycleFixture(ProxyServer proxy) {
        return lifecycleFixture(proxy, ignored -> false);
    }

    private static LifecycleFixture lifecycleFixture(ProxyServer proxy,
                                                     java.util.function.Predicate<Player> hidden) {
        ChannelRegistry channels = new ChannelRegistry(List.of(new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "send", "receive", "bypass", List.of(), "<message>")));
        PlayerStateService states = new PlayerStateService(
                new InMemorySocialRepository("global"), channels, "global");
        ConversationTracker conversations = new ConversationTracker();
        SocialSpyService spies = new SocialSpyService();
        CapturingTransport transport = new CapturingTransport();
        ChatRouter router = new ChatRouter(
                channels,
                (sender, permission, bypassPermission, containsLink) ->
                        CompletableFuture.completedFuture(AccessDecision.allow("", "")),
                states,
                new ChatPolicy(256, 5, Duration.ofSeconds(10)),
                Clock.systemUTC(),
                "bypass");
        VelocityChatService chat = new VelocityChatService(
                proxy, router, transport, conversations, null, null, null, null, null,
                8, Duration.ofSeconds(30));
        NetworkMessageService messages = new NetworkMessageService(transport, null, null, null, null);
        messages.onPresence((leave, join) -> {
            if (leave != null) {
                transport.presence.add("leave " + leave.senderServerId());
            }
            if (join != null) {
                transport.presence.add("join " + join.senderServerId());
            }
        });
        PlayerLifecycleListener listener = new PlayerLifecycleListener(
                null, proxy, null, states, conversations, spies, chat, messages, null, hidden);
        return new LifecycleFixture(listener, states, conversations, spies, transport);
    }

    private static RegisteredServer registeredServer(String serverName) {
        return (RegisteredServer) Proxy.newProxyInstance(
                RegisteredServer.class.getClassLoader(), new Class<?>[]{RegisteredServer.class},
                (ignored, method, arguments) -> method.getName().equals("getServerInfo")
                        ? serverInfo(serverName)
                        : defaultValue(method.getReturnType()));
    }

    private static ServerInfo serverInfo(String serverName) {
        return new ServerInfo(serverName, new InetSocketAddress("127.0.0.1", 25565));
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

    private record LifecycleFixture(
            PlayerLifecycleListener listener,
            PlayerStateService states,
            ConversationTracker conversations,
            SocialSpyService spies,
            CapturingTransport transport
    ) {
    }

    private static final class CapturingTransport implements MessageTransport {
        private final List<String> presence = new ArrayList<>();
        private final List<ApprovedMessage> published = new ArrayList<>();

        @Override
        public void start(Consumer<ApprovedMessage> listener) {
        }

        @Override
        public CompletionStage<Void> publish(ApprovedMessage message) {
            published.add(message);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() {
        }
    }
}
