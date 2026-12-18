package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.utility.TeleportPreferences;
import dev.tkkr.moonbase.utility.TeleportPreferences.Preference;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import org.slf4j.Logger;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Teleport preferences shared by every proxy that uses the same MariaDB database. Settings are read when a player
 * joins this proxy. Removing a friendship can revoke an individual grant from another proxy.
 */
public final class MariaDbTeleportPreferenceStore implements TeleportPreferenceStore {
    @FunctionalInterface
    private interface SqlSupplier<T> {
        T get(Connection connection) throws SQLException;
    }

    private final DataSource dataSource;
    private final Logger logger;
    private final String table;
    /** One worker keeps each player's reads and writes in order. */
    private final ThreadPoolExecutor executor;
    // A login must not inherit a previous login's grants or bypass a saved opt-out while loading.
    private static final Preference BLOCKED = new Preference(false, false);
    private static final class Session {
        volatile Preference preference = BLOCKED;
    }

    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    public MariaDbTeleportPreferenceStore(DataSource dataSource, AppConfig.MariaDb config, Logger logger)
            throws SQLException {
        this.dataSource = dataSource;
        this.logger = logger;
        table = MariaDbSocialRepository.table(config.tablePrefix + "_teleport_preferences");
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        player_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        auto_accept BOOLEAN NOT NULL,
                        teleport_enabled BOOLEAN NOT NULL,
                        updated_at BIGINT NOT NULL,
                        PRIMARY KEY (player_id)
                    ) ENGINE=InnoDB
                    """.formatted(table));
            statement.executeUpdate("ALTER TABLE " + table + " ADD COLUMN IF NOT EXISTS trusted TEXT");
        }
        executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(config.maxQueuedOperations),
                Thread.ofPlatform().name("moonbase-teleport-preferences-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

    @Override
    public Preference get(UUID player) {
        Session session = sessions.get(player);
        return session == null ? BLOCKED : session.preference;
    }

    @Override
    public CompletionStage<Boolean> accepts(UUID player, UUID requester, boolean here) {
        Session session = sessions.get(player);
        if (session == null) return CompletableFuture.completedFuture(false);
        Preference cached = session.preference;
        // Only an individual grant can be revoked remotely while its owner stays connected.
        boolean accepted = cached.accepts(requester, here);
        if (!accepted || cached.autoAccept()) return CompletableFuture.completedFuture(accepted);
        return supply(connection -> {
            session.preference = read(connection, player);
            return sessions.get(player) == session && session.preference.accepts(requester, here);
        });
    }

    @Override
    public CompletionStage<Void> trust(UUID player, UUID target, boolean allow) {
        return change(player, current -> current.trust(target, allow)).thenAccept(saved -> {});
    }

    @Override
    public void load(UUID player) {
        Session session = new Session();
        sessions.put(player, session);
        supply(connection -> {
            session.preference = read(connection, player);
            return null;
        }).whenComplete((unused, failure) -> {
            if (failure != null) {
                logger.warn("Moonbase could not read teleport preferences for {} from MariaDB", player, failure);
            }
        });
    }

    @Override
    public void forget(UUID player) {
        sessions.remove(player);
    }

    @Override
    public CompletionStage<Boolean> update(UUID player, boolean automatic, Boolean requested) {
        return change(player, current -> current.toggle(automatic, requested)).thenApply(saved -> saved.value(automatic));
    }

    private CompletionStage<Preference> change(UUID player, java.util.function.UnaryOperator<Preference> change) {
        Session session = sessions.get(player);
        return supply(connection -> {
            // Serialize a remote revocation with local changes, even on the first write for this player.
            Preference replacement = MariaDbTransaction.run(connection, tx -> {
                try (var lock = tx.prepareStatement("INSERT INTO " + table
                        + " (player_id, auto_accept, teleport_enabled, updated_at) VALUES (?, FALSE, TRUE, 0)"
                        + " ON DUPLICATE KEY UPDATE player_id = player_id")) {
                    lock.setString(1, player.toString());
                    lock.executeUpdate();
                }
                Preference current = read(tx, player);
                Preference next = change.apply(current);
                if (!next.equals(current) || next.equals(TeleportPreferences.DEFAULT)) save(tx, player, next);
                return next;
            });
            if (session != null) session.preference = replacement;
            return replacement;
        });
    }

    private void save(Connection connection, UUID player, Preference replacement) throws SQLException {
        if (replacement.equals(TeleportPreferences.DEFAULT)) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM " + table + " WHERE player_id = ?")) {
                statement.setString(1, player.toString());
                statement.executeUpdate();
            }
        } else {
            try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE %s SET auto_accept = ?, teleport_enabled = ?, updated_at = ?, trusted = ?
                    WHERE player_id = ?
                    """.formatted(table))) {
                statement.setBoolean(1, replacement.autoAccept());
                statement.setBoolean(2, replacement.enabled());
                statement.setLong(3, System.currentTimeMillis());
                statement.setString(4, replacement.encodeTrusted());
                statement.setString(5, player.toString());
                statement.executeUpdate();
            }
        }
    }

    private Preference read(Connection connection, UUID player) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT auto_accept, teleport_enabled, trusted FROM " + table + " WHERE player_id = ?")) {
            statement.setString(1, player.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? new Preference(result.getBoolean(1), result.getBoolean(2),
                        Preference.decodeTrusted(result.getString(3)))
                        : TeleportPreferences.DEFAULT;
            }
        }
    }

    private <T> CompletionStage<T> supply(SqlSupplier<T> supplier) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try (Connection connection = dataSource.getConnection()) {
                    return supplier.get(connection);
                } catch (SQLException failure) {
                    throw new CompletionException(failure);
                }
            }, executor);
        } catch (RejectedExecutionException failure) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("MariaDB teleport preference queue is full", failure));
        }
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
