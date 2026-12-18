package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import dev.tkkr.moonbase.link.BackendActions;
import dev.tkkr.moonbase.link.BackendActions.Action;
import dev.tkkr.moonbase.link.BackendActions.Type;
import dev.tkkr.moonbase.link.MoonbaseLog;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Correlates authenticated responses with the exact backend connection and request. */
final class BackendRequests implements AutoCloseable {
    private record Pending(ServerConnection connection, CompletableFuture<String> result) {
    }

    private final BackendActions actions;
    private final MinecraftChannelIdentifier channel = MinecraftChannelIdentifier.from(BackendActions.CHANNEL);
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final ProxyServer proxy;
    private final MoonbaseLog log;

    BackendRequests(ProxyServer proxy, byte[] secret, MoonbaseLog log) {
        this.proxy = proxy;
        this.log = log;
        actions = new BackendActions(secret, log);
        proxy.getChannelRegistrar().register(channel);
    }

    Action receive(PluginMessageEvent event) {
        if (!channel.equals(event.getIdentifier())) return null;
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection connection)) return null;
        var player = connection.getPlayer();
        if (player.getCurrentServer().orElse(null) != connection
                || proxy.getPlayer(player.getUniqueId()).orElse(null) != player) return null;
        Action reply = actions.decode(player.getUniqueId(), event.getData(), true);
        if (reply == null || reply.type() != Type.SUCCESS && reply.type() != Type.FAILURE) return reply;
        Pending sent = pending.get(reply.request());
        if (sent != null && sent.connection() == connection && pending.remove(reply.request(), sent)) {
            sent.result().complete(reply.type() == Type.SUCCESS ? reply.value() : null);
        }
        return null;
    }

    CompletableFuture<String> request(ServerConnection connection, Action action, long timeoutMillis) {
        var result = new CompletableFuture<String>();
        Pending waiting = new Pending(connection, result);
        pending.put(action.request(), waiting);
        String server = connection.getServerInfo().getName();
        result.orTimeout(timeoutMillis, TimeUnit.MILLISECONDS).whenComplete((success, error) -> {
            pending.remove(action.request(), waiting);
            if (error instanceof java.util.concurrent.TimeoutException && connection.getPlayer().isActive()) {
                log.warnLimited("timeout-" + server, "Backend \"" + server + "\" did not answer a " + action.type()
                        + " action for " + connection.getPlayer().getUsername() + " within " + timeoutMillis + " ms. Check that it runs "
                        + "the same Moonbase version with the same MOONBASE_LINK_SECRET and MOONBASE_PROXY_URL set.");
            }
        });
        try {
            if (!connection.sendPluginMessage(channel, actions.encode(connection.getPlayer().getUniqueId(), action))) {
                log.warnLimited("unsent-" + server, "Could not send a " + action.type() + " action to backend \""
                        + server + "\" for " + connection.getPlayer().getUsername() + ".");
                result.complete(null);
            }
        } catch (RuntimeException failure) {
            log.warnLimited("encode-" + action.type(), "Could not send a " + action.type() + " action to backend \""
                    + server + "\": " + failure.getMessage());
            result.completeExceptionally(failure);
        }
        return result;
    }

    @Override
    public void close() {
        proxy.getChannelRegistrar().unregister(channel);
        pending.values().forEach(request -> request.result().complete(null));
    }
}
