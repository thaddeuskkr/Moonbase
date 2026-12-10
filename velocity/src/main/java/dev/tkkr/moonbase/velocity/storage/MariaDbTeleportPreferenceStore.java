package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.utility.TeleportPreferences;
import dev.tkkr.moonbase.utility.TeleportPreferences.Preference;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import org.slf4j.Logger;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.Set;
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
 * joins this proxy and kept until they leave; only the proxy a player is connected to changes them.
 */
public final class MariaDbTeleportPreferenceStore implements TeleportPreferenceStore {
    @FunctionalInterface
    private interface SqlSupplier<T> {
        T get() throws SQLException;
    }

    private final DataSource dataSource;
    private final Logger logger;
    private final String table;
    /** One worker keeps each player's reads and writes in order. */
    private final ThreadPoolExecutor executor;
    private final Map<UUID, Preference> cache = new ConcurrentHashMap<>();
    private final Set<UUID> tracked = ConcurrentHashMap.newKeySet();

    /**
     * Opens the store and imports {@code legacy}, the preferences file of a proxy that used file storage, renaming it
     * once its settings are saved. Settings already in the database take precedence.
     */
    public MariaDbTeleportPreferenceStore(DataSource dataSource, AppConfig.MariaDb config, Path legacy, Logger logger)
            throws SQLException, IOException {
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
        }
        importLegacy(legacy);
        executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(config.maxQueuedOperations),
                Thread.ofPlatform().name("moonbase-teleport-preferences-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

    private void importLegacy(Path legacy) throws SQLException, IOException {
        if (legacy == null || Files.notExists(legacy)) {
            return;
        }
        Map<UUID, Preference> stored = new TeleportPreferences(legacy).all();
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     INSERT IGNORE INTO %s (player_id, auto_accept, teleport_enabled, updated_at)
                     VALUES (?, ?, ?, ?)
                     """.formatted(table))) {
            for (var entry : stored.entrySet()) {
                statement.setString(1, entry.getKey().toString());
                statement.setBoolean(2, entry.getValue().autoAccept());
                statement.setBoolean(3, entry.getValue().enabled());
                statement.setLong(4, System.currentTimeMillis());
                statement.addBatch();
            }
            statement.executeBatch();
        }
        Path imported = StorageFiles.retire(legacy);
        logger.info("Imported {} teleport preferences from {} into MariaDB and renamed the file to {}",
                stored.size(), legacy.getFileName(), imported.getFileName());
    }

    @Override
    public boolean autoAccept(UUID player) {
        return cache.getOrDefault(player, TeleportPreferences.DEFAULT).autoAccept();
    }

    @Override
    public boolean allowsTeleport(UUID player) {
        return cache.getOrDefault(player, TeleportPreferences.DEFAULT).enabled();
    }

    @Override
    public void load(UUID player) {
        tracked.add(player);
        supply(() -> read(player)).whenComplete((preference, failure) -> {
            if (failure != null) {
                logger.warn("Moonbase could not read teleport preferences for {} from MariaDB", player, failure);
            } else {
                remember(player, preference);
            }
        });
    }

    @Override
    public void forget(UUID player) {
        tracked.remove(player);
        cache.remove(player);
    }

    @Override
    public CompletionStage<Boolean> update(UUID player, boolean automatic, Boolean requested) {
        return supply(() -> {
            Preference replacement = read(player).toggle(automatic, requested);
            try (Connection connection = dataSource.getConnection()) {
                if (replacement.equals(TeleportPreferences.DEFAULT)) {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "DELETE FROM " + table + " WHERE player_id = ?")) {
                        statement.setString(1, player.toString());
                        statement.executeUpdate();
                    }
                } else {
                    try (PreparedStatement statement = connection.prepareStatement("""
                            INSERT INTO %s (player_id, auto_accept, teleport_enabled, updated_at)
                            VALUES (?, ?, ?, ?)
                            ON DUPLICATE KEY UPDATE auto_accept = VALUE(auto_accept),
                                teleport_enabled = VALUE(teleport_enabled), updated_at = VALUE(updated_at)
                            """.formatted(table))) {
                        statement.setString(1, player.toString());
                        statement.setBoolean(2, replacement.autoAccept());
                        statement.setBoolean(3, replacement.enabled());
                        statement.setLong(4, System.currentTimeMillis());
                        statement.executeUpdate();
                    }
                }
            }
            remember(player, replacement);
            return replacement.value(automatic);
        });
    }

    private void remember(UUID player, Preference preference) {
        if (tracked.contains(player)) {
            cache.put(player, preference);
        }
    }

    private Preference read(UUID player) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT auto_accept, teleport_enabled FROM " + table + " WHERE player_id = ?")) {
            statement.setString(1, player.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? new Preference(result.getBoolean(1), result.getBoolean(2))
                        : TeleportPreferences.DEFAULT;
            }
        }
    }

    private <T> CompletionStage<T> supply(SqlSupplier<T> supplier) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return supplier.get();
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
