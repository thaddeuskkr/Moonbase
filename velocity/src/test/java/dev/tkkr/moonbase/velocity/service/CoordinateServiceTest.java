package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.ChannelRegistrar;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.Coordinates;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoordinateServiceTest {
    private final ProxyServer proxy = stub(ProxyServer.class, (p, m, args) ->
            stub(ChannelRegistrar.class, (r, method, arguments) -> null));
    private final Player player = stub(Player.class, (p, method, args) -> switch (method.getName()) {
        case "isActive" -> true;
        case "getCurrentServer" -> Optional.ofNullable(this.current);
        default -> throw new AssertionError(method);
    });
    private final ServerConnection origin = connection();
    private ServerConnection current = origin;
    private byte[] packet;
    private boolean failSend;

    @Test
    void onlyTheCurrentOriginalConnectionCanAnswerTheVersionedRequest() throws Exception {
        try (var service = new CoordinateService(proxy, new AppConfig.Coordinates())) {
            var result = service.enrich(player, origin, message("[coords]")).toCompletableFuture();
            var bytes = new ByteArrayOutputStream();
            try (var output = new DataOutputStream(bytes)) {
                output.write(replyHeader());
                output.writeInt(-120);
                output.writeInt(72);
                output.writeInt(884);
                output.writeUTF("minecraft:the_end");
            }
            byte[] reply = bytes.toByteArray();
            var event = new PluginMessageEvent(origin, player, CoordinateService.CHANNEL, reply);
            service.onPluginMessage(new PluginMessageEvent(connection(), player, CoordinateService.CHANNEL, reply));
            service.onPluginMessage(new PluginMessageEvent(origin, player, CoordinateService.CHANNEL,
                    Arrays.copyOf(reply, reply.length - 1)));
            current = connection();
            service.onPluginMessage(event);
            assertFalse(result.isDone());
            current = origin;
            service.onPluginMessage(event);
            assertEquals(new Coordinates(-120, 72, 884, "minecraft:the_end"),
                    result.join().findCoordinates().orElseThrow());
        }
    }

    @Test
    void itemRequestsRejectSwitchedPlayersEmptyHandsAndSendFailures() {
        try (var service = new ItemLinkService(proxy, new AppConfig.ItemLinks())) {
            var message = message("[item]");
            current = connection();
            assertItemFailure(service.enrich(player, origin, message));
            assertNull(packet);
            current = origin;
            var waiting = service.enrich(player, origin, message);
            byte[] emptyHand = Arrays.copyOf(replyHeader(), 19);
            service.onPluginMessage(new PluginMessageEvent(connection(), player, ItemLinkService.CHANNEL, emptyHand));
            assertFalse(waiting.toCompletableFuture().isDone());
            service.onPluginMessage(new PluginMessageEvent(origin, player, ItemLinkService.CHANNEL, emptyHand));
            assertItemFailure(waiting);
            failSend = true;
            assertItemFailure(service.enrich(player, origin, message));
        }
    }

    @Test
    void closeFailsOutstandingAndSubsequentRequests() {
        var service = new ItemLinkService(proxy, new AppConfig.ItemLinks());
        var message = message("[item]");
        var waiting = service.enrich(player, origin, message);
        service.close();
        assertItemFailure(waiting);
        packet = null;
        assertItemFailure(service.enrich(player, origin, message));
        assertNull(packet);
    }

    private static void assertItemFailure(CompletionStage<ApprovedMessage> result) {
        var future = result.toCompletableFuture();
        assertTrue(future.isCompletedExceptionally());
        assertInstanceOf(ItemLinkService.ItemLinkException.class,
                assertThrows(CompletionException.class, future::join).getCause());
    }

    private byte[] replyHeader() {
        assertEquals(18, packet.length);
        assertEquals(1, packet[0]);
        assertEquals(0, packet[1]);
        byte[] reply = packet.clone();
        reply[1] = 1;
        return reply;
    }

    private ServerConnection connection() {
        return stub(ServerConnection.class, (p, method, args) -> switch (method.getName()) {
            case "getPlayer" -> player;
            case "sendPluginMessage" -> {
                if (failSend) throw new IllegalStateException("disconnected");
                packet = (byte[]) args[1];
                yield true;
            }
            default -> throw new AssertionError(method);
        });
    }

    private static ApprovedMessage message(String content) {
        return new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "global", "Global", "global", ChannelScope.GLOBAL, UUID.randomUUID(),
                "Alice", "origin", "", "", content, Set.of(), null, Set.of());
    }

    private static <T> T stub(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
