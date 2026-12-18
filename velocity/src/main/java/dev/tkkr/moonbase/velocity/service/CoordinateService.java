package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.Coordinates;
import dev.tkkr.moonbase.velocity.config.AppConfig;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class CoordinateService implements AutoCloseable {
    public static final MinecraftChannelIdentifier CHANNEL =
            MinecraftChannelIdentifier.create("moonbase", "coords");

    private final NativeChatRequests<Coordinates> requests;
    private volatile AppConfig.Coordinates config;

    public CoordinateService(ProxyServer proxy, AppConfig.Coordinates config) {
        this.config = config;
        requests = new NativeChatRequests<>(proxy, CHANNEL, CoordinateException::new);
    }

    public void reconfigure(AppConfig.Coordinates config) {
        this.config = config;
    }

    public CompletionStage<ApprovedMessage> enrich(Player sender, ServerConnection origin, ApprovedMessage message) {
        AppConfig.Coordinates current = config;
        if (!current.enabled || current.placeholders.stream().noneMatch(message.content()::contains)) {
            return CompletableFuture.completedFuture(message);
        }
        return requests.request(sender, origin, current.responseTimeoutMillis).thenApply(message::withCoordinates);
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        requests.receive(event, input -> new Coordinates(
                input.readInt(), input.readInt(), input.readInt(), input.readUTF()));
    }

    @Override
    public void close() {
        requests.close();
    }

    public static final class CoordinateException extends RuntimeException {
        public CoordinateException(String message) {
            super(message);
        }
    }
}
