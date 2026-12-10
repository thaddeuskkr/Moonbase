package dev.tkkr.moonbase.velocity.delivery;

import com.velocitypowered.api.network.ProtocolState;
import com.velocitypowered.api.proxy.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalChatBufferTest {
    private final Instant now = Instant.parse("2026-12-10T00:00:00Z");
    private final GlobalChatBuffer buffer = new GlobalChatBuffer(Clock.fixed(now, ZoneOffset.UTC));
    private final AtomicReference<ProtocolState> state = new AtomicReference<>(ProtocolState.PLAY);
    private final Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
            new Class<?>[]{Player.class}, (self, method, arguments) -> switch (method.getName()) {
                case "getProtocolState" -> state.get();
                case "isActive" -> true;
                case "hashCode" -> System.identityHashCode(self);
                case "equals" -> self == arguments[0];
                default -> null;
            });
    private final List<String> received = new ArrayList<>();

    @Test
    void defersGlobalDeliveryUntilPlayAndPreservesOrder() {
        send("before");
        buffer.begin(player);
        send("first");
        buffer.flushReady();
        state.set(ProtocolState.CONFIGURATION);
        buffer.entered(player);
        send("second");
        buffer.flushReady();
        assertEquals(List.of("before"), received);

        state.set(ProtocolState.PLAY);
        buffer.flushReady();
        buffer.flushReady();
        send("after");

        assertEquals(List.of("before", "first", "second", "after"), received);
    }

    @Test
    void dropsExpiredAndDisconnectedMessages() {
        state.set(ProtocolState.CONFIGURATION);
        buffer.deliver(player, now, () -> received.add("expired"));
        state.set(ProtocolState.PLAY);
        buffer.finish(player);
        assertEquals(List.of(), received);

        state.set(ProtocolState.CONFIGURATION);
        send("disconnected");
        buffer.disconnect(player);
        state.set(ProtocolState.PLAY);
        buffer.flushReady();
        assertEquals(List.of(), received);
    }

    private void send(String message) {
        buffer.deliver(player, now.plusSeconds(30), () -> received.add(message));
    }
}
