package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.permission.Tristate;
import com.velocitypowered.api.proxy.Player;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.Coordinates;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.core.model.ItemLink;
import dev.tkkr.moonbase.core.service.MessageTransport;
import dev.tkkr.moonbase.utility.Alert;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NetworkMessageServiceTest {
    @Test
    void observerOnlyReceivesSuccessfulExplicitBroadcasts() {
        var transport = new CapturingTransport();
        var messages = new NetworkMessageService(transport,
                (source, origin, message) -> CompletableFuture.completedFuture(message));
        var observed = new ArrayList<ApprovedMessage>();
        messages.onBroadcast(source -> observed::add);
        messages.playerJoined(player(), "lobby").toCompletableFuture().join();
        messages.playerLeft(player(), "lobby").toCompletableFuture().join();
        messages.broadcast(console(), "Network").toCompletableFuture().join();
        messages.broadcast(player(), List.of("lobby"), "Local").toCompletableFuture().join();
        transport.fail = true;
        org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.CompletionException.class,
                () -> messages.broadcast(console(), "Failed").toCompletableFuture().join());
        assertEquals(List.of("Network", "Local"), observed.stream().map(ApprovedMessage::content).toList());
    }

    @Test
    void targetedAlertCarriesItsScopeAndUsesTheSameIdOnEveryProxy() {
        var transport = new CapturingTransport();
        var messages = new NetworkMessageService(transport, (source, origin, message) -> CompletableFuture.completedFuture(message));
        var observed = new ArrayList<ApprovedMessage>();
        messages.onBroadcast(source -> observed::add);
        var alert = Alert.decode("server lobby,smp countdown 3m10s red all Race day");
        String id = messages.alert(console(), alert).toCompletableFuture().join();
        assertEquals(Alert.id(transport.published.messageId()), id);
        assertEquals(alert, Alert.decode(transport.published.content()));
        assertEquals(List.of("lobby", "smp"), transport.published.targetServers());
        assertEquals(transport.published.withContent("Race day · 3:10"), observed.getFirst());
        messages.alert(console(), Alert.decode("stop " + id)).toCompletableFuture().join();
        assertEquals(id, Alert.decode(transport.published.content()).stopId());
        assertEquals(1, observed.size());
    }

    @Test
    void playerBroadcastIsEnrichedBeforePublishing() {
        CapturingTransport transport = new CapturingTransport();
        ItemLink linkedItem = new ItemLink("minecraft:diamond", 2, "Diamond");
        Coordinates coordinates = new Coordinates(10, 70, -30, "minecraft:overworld");
        NetworkMessageService messages = new NetworkMessageService(
                transport,
                (player, origin, message) -> CompletableFuture.completedFuture(
                        message.withItemLink(linkedItem).withCoordinates(coordinates)));

        messages.broadcast(player(), "Look: [item] at [coords]").toCompletableFuture().join();

        assertEquals(RouteKind.BROADCAST, transport.published.routeKind());
        assertEquals("Look: [item] at [coords]", transport.published.content());
        assertEquals(linkedItem, transport.published.itemLink());
        assertEquals(coordinates, transport.published.findCoordinates().orElseThrow());
    }

    @Test
    void serverBroadcastNamesItsTargetsInTheRoute() {
        CapturingTransport transport = new CapturingTransport();
        NetworkMessageService messages = new NetworkMessageService(
                transport, (player, origin, message) -> CompletableFuture.completedFuture(message));

        messages.broadcast(player(), List.of("lobby", "survival"), "Restarting").toCompletableFuture().join();

        assertEquals(RouteKind.SERVER_BROADCAST, transport.published.routeKind());
        assertEquals(List.of("lobby", "survival"), transport.published.targetServers());
        assertEquals("Broadcast", transport.published.routeDisplayName());
        assertEquals("Restarting", transport.published.content());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> messages.broadcast(player(), List.of("a,b"), "x"));
    }

    @Test
    void lifecycleMessagesPublishGlobalAndServerScopedVariants() {
        CapturingTransport transport = new CapturingTransport();
        NetworkMessageService messages = new NetworkMessageService(
                transport, (player, origin, message) -> CompletableFuture.completedFuture(message));
        Player player = player();

        messages.playerJoined(player, "lobby").toCompletableFuture().join();

        ApprovedMessage globalJoin = transport.publishedMessages.get(0);
        ApprovedMessage localJoin = transport.publishedMessages.get(1);
        assertEquals(RouteKind.BROADCAST, globalJoin.routeKind());
        assertEquals(ChannelScope.GLOBAL, globalJoin.channelScope());
        org.junit.jupiter.api.Assertions.assertTrue(globalJoin.hasGlobalJoinMarker());
        assertEquals("Broadcaster joined the network.", globalJoin.content());
        assertEquals(RouteKind.CHANNEL, localJoin.routeKind());
        assertEquals(ChannelScope.SERVER, localJoin.channelScope());
        assertEquals("lobby", localJoin.senderServerId());
        org.junit.jupiter.api.Assertions.assertTrue(localJoin.hasJoinMarker());
        org.junit.jupiter.api.Assertions.assertTrue(localJoin.hasLocalPresenceCopyMarker());
        org.junit.jupiter.api.Assertions.assertFalse(localJoin.hasServerSwitchMarker());
        assertEquals("Broadcaster joined the server.", localJoin.content());

        messages.playerLeft(player, "survival").toCompletableFuture().join();

        ApprovedMessage globalLeave = transport.publishedMessages.get(2);
        ApprovedMessage localLeave = transport.publishedMessages.get(3);
        org.junit.jupiter.api.Assertions.assertTrue(globalLeave.hasGlobalLeaveMarker());
        assertEquals("Broadcaster left the network.", globalLeave.content());
        assertEquals("survival", localLeave.senderServerId());
        org.junit.jupiter.api.Assertions.assertTrue(localLeave.hasLeaveMarker());
        org.junit.jupiter.api.Assertions.assertTrue(localLeave.hasLocalPresenceCopyMarker());
        org.junit.jupiter.api.Assertions.assertFalse(localLeave.hasServerSwitchMarker());
        assertEquals("Broadcaster left the server.", localLeave.content());

        messages.playerSwitchedServers(
                player, "survival", "minigames").toCompletableFuture().join();

        ApprovedMessage switchLeave = transport.publishedMessages.get(4);
        ApprovedMessage switchJoin = transport.publishedMessages.get(5);
        ApprovedMessage switchSummary = transport.publishedMessages.get(6);
        assertEquals(7, transport.publishedMessages.size());
        assertEquals(ChannelScope.SERVER, switchLeave.channelScope());
        assertEquals("survival", switchLeave.senderServerId());
        org.junit.jupiter.api.Assertions.assertTrue(switchLeave.hasLeaveMarker());
        org.junit.jupiter.api.Assertions.assertFalse(switchLeave.hasLocalPresenceCopyMarker());
        org.junit.jupiter.api.Assertions.assertFalse(switchLeave.hasServerSwitchMarker());
        assertEquals(ChannelScope.SERVER, switchJoin.channelScope());
        assertEquals("minigames", switchJoin.senderServerId());
        org.junit.jupiter.api.Assertions.assertTrue(switchJoin.hasJoinMarker());
        org.junit.jupiter.api.Assertions.assertFalse(switchJoin.hasLocalPresenceCopyMarker());
        org.junit.jupiter.api.Assertions.assertFalse(switchJoin.hasServerSwitchMarker());
        assertEquals(RouteKind.CHANNEL, switchSummary.routeKind());
        assertEquals(ChannelScope.SERVER, switchSummary.channelScope());
        assertEquals("survival", switchSummary.routeId());
        assertEquals("minigames", switchSummary.routeDisplayName());
        assertEquals("", switchSummary.senderServerId());
        assertEquals("Broadcaster left survival and joined minigames.", switchSummary.content());
        org.junit.jupiter.api.Assertions.assertTrue(switchSummary.hasJoinMarker());
        org.junit.jupiter.api.Assertions.assertTrue(switchSummary.hasServerSwitchMarker());
    }

    @Test
    void chatClearCarriesTheChannelScopeAndSenderDecoration() {
        CapturingTransport transport = new CapturingTransport();
        NetworkMessageService messages = new NetworkMessageService(
                transport, (player, origin, message) -> CompletableFuture.completedFuture(message));
        ChannelDefinition global = new ChannelDefinition("global", "Global", ChannelScope.GLOBAL,
                "send", "receive", "bypass", List.of("g"), "<message>");

        messages.clearChat(console(), global, "[Admin] ", "").toCompletableFuture().join();

        ApprovedMessage clear = transport.published;
        assertEquals(RouteKind.CHAT_CLEAR, clear.routeKind());
        assertEquals("chat_clear:global", clear.routeId());
        assertEquals("Global", clear.routeDisplayName());
        assertEquals("global", clear.channelId());
        assertEquals(ChannelScope.GLOBAL, clear.channelScope());
        assertEquals("Console", clear.senderName());
        assertEquals("proxy", clear.senderServerId());
        assertEquals("[Admin] ", clear.senderPrefix());
        assertEquals("", clear.content());
    }

    private static CommandSource console() {
        return permission -> Tristate.TRUE;
    }

    private static Player player() {
        UUID playerId = UUID.randomUUID();
        return (Player) java.lang.reflect.Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "getUniqueId" -> playerId;
                    case "getUsername" -> "Broadcaster";
                    case "getCurrentServer" -> Optional.empty();
                    default -> defaultValue(method.getReturnType());
                });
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

    private static final class CapturingTransport implements MessageTransport {
        private boolean fail;
        private ApprovedMessage published;
        private final List<ApprovedMessage> publishedMessages = new ArrayList<>();

        @Override
        public void start(Consumer<ApprovedMessage> listener) {
        }

        @Override
        public CompletionStage<Void> publish(ApprovedMessage message) {
            if (fail) {
                return CompletableFuture.failedFuture(new IllegalStateException("Unavailable"));
            }
            published = message;
            publishedMessages.add(message);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() {
        }
    }
}
