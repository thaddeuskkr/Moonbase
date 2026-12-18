package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** Item and coordinate lookups share a wire header and belong to one live backend connection. */
final class NativeChatRequests<T> implements AutoCloseable {
    private static final byte VERSION = 1;
    private static final byte REQUEST = 0;
    private static final byte RESPONSE = 1;

    interface Decoder<T> {
        T read(DataInputStream input) throws IOException;
    }

    private record Pending<T>(Player sender, ServerConnection origin, CompletableFuture<T> result) {
        boolean current() {
            return origin != null && sender.isActive() && origin.getPlayer() == sender
                    && sender.getCurrentServer().orElse(null) == origin;
        }
    }

    private final ProxyServer proxy;
    private final MinecraftChannelIdentifier channel;
    private final Function<String, RuntimeException> failure;
    private final Map<UUID, Pending<T>> pending = new ConcurrentHashMap<>();
    private volatile boolean closed;

    NativeChatRequests(ProxyServer proxy, MinecraftChannelIdentifier channel, Function<String, RuntimeException> failure) {
        this.proxy = proxy;
        this.channel = channel;
        this.failure = failure;
        proxy.getChannelRegistrar().register(channel);
    }

    CompletionStage<T> request(Player sender, ServerConnection origin, long timeoutMillis) {
        Pending<T> request = new Pending<>(sender, origin, new CompletableFuture<>());
        if (!request.current()) {
            return CompletableFuture.failedFuture(failure.apply("The original backend is no longer connected."));
        }
        UUID id = UUID.randomUUID();
        pending.put(id, request);
        // Check after registration so a concurrent close cannot strand this future.
        if (closed) {
            fail(id, "Moonbase is shutting down.");
            return request.result();
        }
        byte[] payload = ByteBuffer.allocate(18).put(VERSION).put(REQUEST)
                .putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
        try {
            if (origin.sendPluginMessage(channel, payload)) {
                CompletableFuture.delayedExecutor(timeoutMillis, TimeUnit.MILLISECONDS)
                        .execute(() -> fail(id, "The backend did not answer the request."));
            } else {
                fail(id, "The backend did not accept the request.");
            }
        } catch (RuntimeException error) {
            pending.remove(id);
            request.result().completeExceptionally(failure.apply("Could not send the request.").initCause(error));
        }
        return request.result();
    }

    void receive(PluginMessageEvent event, Decoder<T> decoder) {
        if (!channel.equals(event.getIdentifier())) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection source)) return;

        try (var input = new DataInputStream(new ByteArrayInputStream(event.getData()))) {
            if (input.readByte() != VERSION || input.readByte() != RESPONSE) return;
            UUID id = new UUID(input.readLong(), input.readLong());
            Pending<T> request = pending.get(id);
            if (request == null || request.origin() != source || !request.current()) return;

            T value = decoder.read(input);
            if (input.available() != 0) return;
            if (value == null) {
                fail(id, "The requested value is unavailable.");
            } else if (pending.remove(id, request)) {
                request.result().complete(value);
            }
        } catch (IOException | IllegalArgumentException ignored) {
            // A malformed response cannot consume a valid pending request.
        }
    }

    private void fail(UUID id, String reason) {
        Pending<T> request = pending.remove(id);
        if (request != null) request.result().completeExceptionally(failure.apply(reason));
    }

    @Override
    public void close() {
        closed = true;
        pending.keySet().forEach(id -> fail(id, "Moonbase is shutting down."));
        proxy.getChannelRegistrar().unregister(channel);
    }
}
