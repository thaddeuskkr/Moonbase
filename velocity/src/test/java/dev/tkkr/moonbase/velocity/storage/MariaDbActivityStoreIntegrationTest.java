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
            for (String suffix : List.of("player_activity", "playtime", "activity_commits", "teleport_preferences", "group_invites",
                    "group_members", "ignores", "groups", "player_settings", "players")) {
                statement.executeUpdate("DROP TABLE IF EXISTS `" + config.tablePrefix + "_" + suffix + "`");
            }
        }
    }

    private MariaDbActivityStore store() throws Exception {
        return new MariaDbActivityStore(repository.dataSource(), config, clock, NOPLogger.NOP_LOGGER);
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
    void retriesAnUnacknowledgedCommitWithoutRepeatingPlaytime() throws Exception {
        var loseReply = new java.util.concurrent.atomic.AtomicBoolean();
        var delegate = repository.dataSource();
        var source = (javax.sql.DataSource) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{javax.sql.DataSource.class}, (proxy, method, args) -> {
                    var result = method.invoke(delegate, args);
                    if (!(result instanceof Connection connection)) {
                        return result;
                    }
                    return java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                            new Class<?>[]{Connection.class}, (ignored, operation, arguments) -> {
                                var value = operation.invoke(connection, arguments);
                                if (operation.getName().equals("commit") && loseReply.getAndSet(false)) {
                                    throw new java.sql.SQLException("Lost commit acknowledgement");
                                }
                                return value;
                            });
                });
        UUID player = UUID.randomUUID();
        try (var one = new MariaDbActivityStore(source, config, clock, NOPLogger.NOP_LOGGER); var two = store()) {
            one.connect(player, "Alice", "lobby", new Object());
            settle(one);
            clock.advance(30);
            loseReply.set(true);
            one.checkpoint();
            settle(one);
            assertFalse(loseReply.get());
            assertEquals(30000L, view(two, "Alice").totalMillis());
            clock.advance(10);
            one.checkpoint();
            settle(one);
            assertEquals(40000L, view(two, "Alice").totalMillis());
        }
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
            clock.advance(12);
            one.hidden(player, true);
            Instant vanished = clock.instant();
            clock.advance(30);
            one.connect(player, "Alice", "private", session, true);
            one.checkpoint();
            settle(one);
            var remote = two.find(player).toCompletableFuture().join();
            assertTrue(remote.hidden());
            var frozen = remote.view().lastVisible();
            assertEquals(vanished, frozen.lastSeen());
            assertFalse(frozen.online());
            assertEquals(Map.of("lobby", 12000L), frozen.serverMillis());
            assertEquals(frozen, one.find(player).toCompletableFuture().join().view().lastVisible());
            clock.advance(60);
            one.disconnect(player, session);
            settle(one);
            assertEquals(frozen, view(two, "Alice").lastVisible());
            one.connect(player, "Alice", "private", new Object(), true);
            settle(one);
            assertEquals(frozen, view(two, "Alice").lastVisible());
            one.hidden(player, false);
            settle(one);
            assertNull(view(two, "Alice").lastVisible());
            assertEquals(102000, view(two, "Alice").totalMillis());
        }
    }

    @Test
    void hiddenJoinPreservesPreviousPublicLogoutAndDoesNotInventHistory() throws Exception {
        UUID id = UUID.randomUUID();
        Object session = new Object();
        try (var one = store(); var two = store()) {
            one.connect(id, "Alice", "lobby", session);
            clock.advance(7);
            one.disconnect(id, session);
            Instant logout = clock.instant();
            clock.advance(100);
            one.connect(id, "Alice", "private", new Object(), true);
            one.connect(UUID.randomUUID(), "Bob", "private", new Object(), true);
            settle(one);
            var visible = view(two, "Alice").lastVisible();
            assertEquals(logout, visible.lastSeen());
            assertEquals(Map.of("lobby", 7000L), visible.serverMillis());
            assertNull(view(two, "Bob").lastVisible());
        }
    }

    @Test
    void teleportPreferencesFollowThePlayerBetweenProxies() throws Exception {
        UUID player = UUID.randomUUID();
        try (var one = new MariaDbTeleportPreferenceStore(repository.dataSource(), config, NOPLogger.NOP_LOGGER);
             var two = new MariaDbTeleportPreferenceStore(repository.dataSource(), config, NOPLogger.NOP_LOGGER)) {
            one.load(player);
            assertTrue(one.update(player, true, true).toCompletableFuture().join());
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
