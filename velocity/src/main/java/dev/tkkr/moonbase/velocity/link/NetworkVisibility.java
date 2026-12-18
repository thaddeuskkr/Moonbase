package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** A change belongs to one login. Only its latest backend can settle it. */
final class NetworkVisibility {
    private record Change(Player player, boolean hidden, CompletableFuture<Boolean> result) {}

    // A new token distinguishes re-vanishing on the same connection from an earlier arrival.
    private record Hidden(Player player) {}

    private final Map<UUID, Hidden> hidden = new ConcurrentHashMap<>();
    private final Map<UUID, Change> changes = new HashMap<>();
    private final Predicate<ServerConnection> limbo;
    private final BiFunction<ServerConnection, Boolean, CompletableFuture<Boolean>> send;
    private final BiConsumer<Player, Boolean> changed;
    private final Consumer<ServerConnection> unconfirmed;

    NetworkVisibility(Predicate<ServerConnection> limbo,
                      BiFunction<ServerConnection, Boolean, CompletableFuture<Boolean>> send,
                      BiConsumer<Player, Boolean> changed, Consumer<ServerConnection> unconfirmed) {
        this.limbo = limbo;
        this.send = send;
        this.changed = changed;
        this.unconfirmed = unconfirmed;
    }

    boolean hidden(Player player) {
        Hidden state = hidden.get(player.getUniqueId());
        return state != null && state.player() == player;
    }

    Set<UUID> hiddenIds() {
        return hidden.keySet();
    }

    synchronized void login(Player player, boolean vanished) {
        UUID id = player.getUniqueId();
        Change old = changes.remove(id);
        if (vanished) hidden.put(id, new Hidden(player));
        else hidden.remove(id);
        if (old != null) old.result().complete(null);
    }

    synchronized void disconnect(Player player) {
        UUID id = player.getUniqueId();
        hidden.computeIfPresent(id, (key, current) -> current.player() == player ? null : current);
        Change change = changes.get(id);
        if (change != null && change.player() == player) {
            changes.remove(id);
            change.result().complete(null);
        }
    }

    synchronized CompletableFuture<Boolean> set(Player player, Boolean requested) {
        UUID id = player.getUniqueId();
        Change pending = changes.get(id);
        if (pending != null) {
            return pending.player() == player && (requested == null || requested == pending.hidden())
                    ? pending.result() : CompletableFuture.completedFuture(null);
        }
        boolean next = requested == null ? !hidden(player) : requested;
        if (next == hidden(player)) return CompletableFuture.completedFuture(next);
        var connection = player.getCurrentServer().orElse(null);
        if (connection == null) return CompletableFuture.completedFuture(null);
        var change = new Change(player, next, new CompletableFuture<>());
        changes.put(id, change);
        // Keep both transitions private until the change settles.
        hidden.put(id, new Hidden(player));
        apply(connection, change, false);
        return change.result();
    }

    synchronized void arrived(ServerConnection connection, boolean linked) {
        Player player = connection.getPlayer();
        Change pending = changes.get(player.getUniqueId());
        if (pending != null && pending.player() == player) {
            apply(connection, pending, true);
        } else if (hidden(player)) {
            protect(connection, true);
        } else if (linked) {
            send.apply(connection, false);
        }
    }

    private void apply(ServerConnection connection, Change change, boolean arrival) {
        // In isolated limbo the proxy owns the entire change, including one started before a switch.
        if (limbo.test(connection)) {
            settle(connection, change, arrival, true);
            return;
        }
        send.apply(connection, change.hidden()).whenComplete((ok, error) ->
                settle(connection, change, arrival, Boolean.TRUE.equals(ok)));
    }

    private synchronized void settle(ServerConnection connection, Change change, boolean arrival, boolean ok) {
        Player player = change.player();
        UUID id = player.getUniqueId();
        if (!current(connection) || changes.get(id) != change) return;
        if (!ok && arrival) {
            // One retry on the new backend, within its five-second arrival hold.
            apply(connection, change, false);
            return;
        }
        changes.remove(id);
        if (ok) {
            if (!change.hidden()) hidden.remove(id);
            try {
                changed.accept(player, change.hidden());
            } finally {
                change.result().complete(change.hidden());
            }
            return;
        } else if (change.hidden()) {
            hidden.remove(id);
            send.apply(connection, false);
        } else {
            protect(connection, false);
        }
        change.result().complete(null);
    }

    private void protect(ServerConnection connection, boolean retry) {
        if (limbo.test(connection)) return;
        UUID id = connection.getPlayer().getUniqueId();
        Hidden state = hidden.get(id);
        send.apply(connection, true).whenComplete((ok, error) -> {
            if (Boolean.TRUE.equals(ok)) return;
            synchronized (this) {
                if (!current(connection) || hidden.get(id) != state || changes.containsKey(id)) return;
                if (retry) protect(connection, false);
                else unconfirmed.accept(connection);
            }
        });
    }

    private static boolean current(ServerConnection connection) {
        Player player = connection.getPlayer();
        return player.isActive() && player.getCurrentServer().orElse(null) == connection;
    }
}
