package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

/** A lost acknowledgement, including a clear, is retried on the next presence sample. */
final class PowerToolSync {
    private static final class Update {
        final Set<String> items;
        volatile boolean failed;

        Update(Set<String> items) {
            this.items = Set.copyOf(items);
        }
    }

    private final Map<Player, Update> latest = new ConcurrentHashMap<>();

    void remove(Player player) {
        latest.remove(player);
    }

    void update(Player player, Set<String> items, BiFunction<ServerConnection, String, CompletableFuture<Boolean>> send) {
        Update previous = latest.get(player);
        if (previous == null ? items.isEmpty() : !previous.failed && items.equals(previous.items)) return;
        ServerConnection connection = player.getCurrentServer().orElse(null);
        if (connection == null) return;
        Update update = new Update(items);
        latest.put(player, update);
        send.apply(connection, String.join(",", update.items)).whenComplete((ok, error) -> {
            if (!Boolean.TRUE.equals(ok)) update.failed = true;
            else if (update.items.isEmpty()) latest.remove(player, update);
        });
    }
}
