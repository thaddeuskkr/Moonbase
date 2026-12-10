package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.utility.PlayerActivity;
import dev.tkkr.moonbase.utility.TeleportPreferences;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.helpers.NOPLogger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Runs only when the MOONBASE_TEST_MARIADB_* environment variables are supplied. */
class MariaDbActivityStoreIntegrationTest {
    private static final class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(long seconds) {
            now = now.plus(Duration.ofSeconds(seconds));
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @TempDir Path directory;
    private AppConfig.MariaDb config;
    private MariaDbSocialRepository repository;
    private final MutableClock clock = new MutableClock();

    @BeforeEach
    void connect() throws Exception {
        String jdbcUrl = System.getenv("MOONBASE_TEST_MARIADB_URL");
        assumeTrue(jdbcUrl != null && !jdbcUrl.isBlank(), "MariaDB integration environment is not configured");
        config = new AppConfig.MariaDb();
        config.jdbcUrl = jdbcUrl;
        config.username = System.getenv("MOONBASE_TEST_MARIADB_USERNAME");
        config.password = System.getenv("MOONBASE_TEST_MARIADB_PASSWORD");
        config.tablePrefix = "moonbase_it_" + UUID.randomUUID().toString().substring(0, 8);
        config.maximumPoolSize = 4;
        config.minimumIdle = 0;
        config.workerThreads = 2;
        config.maxQueuedOperations = 64;
        repository = new MariaDbSocialRepository(config, "global");
    }

    @AfterEach
    void dropTables() throws Exception {
        if (repository != null) {
            repository.close();
        }
        if (config == null) {
            return;
        }
        try (Connection connection = DriverManager.getConnection(config.jdbcUrl, config.username, config.password);
             Statement statement = connection.createStatement()) {
            for (String suffix : List.of("player_activity", "playtime", "teleport_preferences", "group_invites",
                    "group_members", "ignores", "groups", "player_settings", "players")) {
                statement.executeUpdate("DROP TABLE IF EXISTS `" + config.tablePrefix + "_" + suffix + "`");
            }
        }
    }

    private MariaDbActivityStore store() throws Exception {
        return new MariaDbActivityStore(repository.dataSource(), config, directory.resolve("missing"), clock,
                NOPLogger.NOP_LOGGER);
    }

    /** Waits for the store's queued saves, which run in order on its single worker. */
    private static void settle(ActivityStore store) {
        store.find(UUID.randomUUID()).toCompletableFuture().join();
    }

    private static PlayerActivity.View view(ActivityStore store, String name) {
        var lookup = store.find(name).toCompletableFuture().join();
        return lookup == null ? null : lookup.view();
    }

    @Test
    void proxiesShareTotalsAndLastSeen() throws Exception {
        UUID player = UUID.randomUUID();
        Object first = new Object();
        Object second = new Object();
        try (var one = store(); var two = store()) {
            one.connect(player, "Alice", "lobby", first);
            clock.advance(10);
            one.connect(player, "Alice", "survival", first);
            clock.advance(5);
            one.checkpoint();
            settle(one);

            var remote = view(two, "aLiCe");
            assertTrue(remote.online());
            assertEquals(Map.of("lobby", 10_000L, "survival", 5_000L), remote.serverMillis());

            one.disconnect(player, first);
            two.connect(player, "Alice", "lobby", second);
            clock.advance(20);
            two.checkpoint();
            settle(one);
            settle(two);
            var moved = view(one, "Alice");
            assertTrue(moved.online());
            assertEquals("lobby", moved.server());
            assertEquals(Map.of("lobby", 30_000L, "survival", 5_000L), moved.serverMillis());

            two.disconnect(player, second);
            settle(two);
            var offline = view(one, "Alice");
            assertFalse(offline.online());
            assertEquals(clock.instant(), offline.lastSeen());
        }
    }

    @Test
    void lateDisconnectKeepsNewerSessionOnline() throws Exception {
        UUID player = UUID.randomUUID();
        Object first = new Object();
        Object second = new Object();
        try (var one = store(); var two = store()) {
            one.connect(player, "Alice", "lobby", first);
            one.checkpoint();
            settle(one);
            clock.advance(1);
            two.connect(player, "Alice", "survival", second);
            two.checkpoint();
            settle(two);
            clock.advance(1);
            one.disconnect(player, first);
            settle(one);

            var current = view(one, "Alice");
            assertTrue(current.online());
            assertEquals("survival", current.server());
        }
    }

    @Test
    void reportsVanishedPlayersOnAnotherProxy() throws Exception {
        UUID player = UUID.randomUUID();
        Object session = new Object();
        try (var one = store(); var two = store()) {
            one.connect(player, "Alice", "lobby", session);
            one.hidden(player, true);
            one.checkpoint();
            settle(one);
            assertTrue(two.find(player).toCompletableFuture().join().hidden());
        }
    }

    @Test
    void importsAndRetiresTheActivityFile() throws Exception {
        UUID player = UUID.randomUUID();
        Path file = directory.resolve("player-activity.properties");
        var legacy = new PlayerActivity(file, clock);
        Object session = new Object();
        legacy.connect(player, "Alice", "lobby", session);
        clock.advance(42);
        legacy.disconnect(player, session);
        legacy.close();

        try (var store = new MariaDbActivityStore(repository.dataSource(), config, file, clock,
                NOPLogger.NOP_LOGGER)) {
            var imported = view(store, "Alice");
            assertFalse(imported.online());
            assertEquals(Map.of("lobby", 42_000L), imported.serverMillis());
        }
        assertFalse(Files.exists(file));
        assertTrue(Files.exists(directory.resolve("player-activity.properties.imported")));
        try (var reopened = store()) {
            assertNull(view(reopened, "Bob"));
        }
    }

    @Test
    void teleportPreferencesFollowThePlayerBetweenProxies() throws Exception {
        UUID player = UUID.randomUUID();
        Path file = directory.resolve("teleport-preferences.properties");
        new TeleportPreferences(file).update(player, true, true);
        try (var one = new MariaDbTeleportPreferenceStore(repository.dataSource(), config, file,
                NOPLogger.NOP_LOGGER);
             var two = new MariaDbTeleportPreferenceStore(repository.dataSource(), config, null,
                     NOPLogger.NOP_LOGGER)) {
            assertFalse(Files.exists(file));
            one.load(player);
            assertFalse(one.update(player, false, false).toCompletableFuture().join());
            assertTrue(one.autoAccept(player));
            assertFalse(one.allowsTeleport(player));

            one.forget(player);
            two.load(player);
            assertTrue(two.update(player, false, null).toCompletableFuture().join());
            assertTrue(two.autoAccept(player));
            assertTrue(two.allowsTeleport(player));
        }
    }
}
