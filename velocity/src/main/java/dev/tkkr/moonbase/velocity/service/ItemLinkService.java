package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ItemLink;
import dev.tkkr.moonbase.velocity.config.AppConfig;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class ItemLinkService implements AutoCloseable {
    public static final MinecraftChannelIdentifier CHANNEL =
            MinecraftChannelIdentifier.create("moonbase", "item");

    private final NativeChatRequests<ItemLink> requests;
    private volatile AppConfig.ItemLinks config;

    public ItemLinkService(ProxyServer proxy, AppConfig.ItemLinks config) {
        this.config = config;
        requests = new NativeChatRequests<>(proxy, CHANNEL, ItemLinkException::new);
    }

    public void reconfigure(AppConfig.ItemLinks config) {
        this.config = config;
    }

    public CompletionStage<ApprovedMessage> enrich(Player sender, ServerConnection origin, ApprovedMessage message) {
        AppConfig.ItemLinks current = config;
        if (!current.enabled || current.placeholders.stream().noneMatch(message.content()::contains)) {
            return CompletableFuture.completedFuture(message);
        }
        return requests.request(sender, origin, current.responseTimeoutMillis).thenApply(message::withItemLink);
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        requests.receive(event, input -> input.readBoolean()
                ? new ItemLink(input.readUTF(), input.readInt(), input.readUTF()) : null);
    }

    @Override
    public void close() {
        requests.close();
    }

    public static final class ItemLinkException extends RuntimeException {
        public ItemLinkException(String message) {
            super(message);
        }
    }
}
