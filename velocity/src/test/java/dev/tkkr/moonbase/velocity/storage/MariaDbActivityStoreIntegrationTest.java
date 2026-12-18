package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.MutableClock;
import dev.tkkr.moonbase.utility.PlayerActivity;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

import java.sql.Connection;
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

class MariaDbActivityStoreIntegrationTest extends MariaDbIntegrationTest {
    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));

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
        var failCommit = new java.util.concurrent.atomic.AtomicBoolean();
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
                                if (operation.getName().equals("commit") && failCommit.getAndSet(false)) {
                                    throw new java.sql.SQLException("Commit failed before reaching MariaDB");
                                }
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
            assertEquals(30000L, one.ranking("-today", 0, 10, player).toCompletableFuture().join().self().millis());
            assertEquals(30000L, view(one, "Alice").totalMillis());
            clock.advance(10);
            one.checkpoint();
            settle(one);
            assertEquals(40000L, view(two, "Alice").totalMillis());
            for (String period : List.of("-today", "-week", "-month")) {
                assertEquals(40000L, two.ranking(period, 0, 10, player).toCompletableFuture().join().self().millis());
            }
            clock.advance(5);
            failCommit.set(true);
            one.checkpoint();
            settle(one);
            assertFalse(failCommit.get());
            assertEquals(40000L, view(two, "Alice").totalMillis());
            assertEquals(45000L, view(one, "Alice").totalMillis());
            assertEquals(45000L, one.ranking("-today", 0, 10, player).toCompletableFuture().join().self().millis());
            one.checkpoint();
            settle(one);
            assertEquals(45000L, view(two, "Alice").totalMillis());
        }
    }

    @Test
    void rankingUsesOneUtcWindowEvenIfTheQueriesCrossMidnight() throws Exception {
        UUID id = UUID.randomUUID();
        try (var store = store()) {
            store.connect(id, "Alice", "lobby", id);
            clock.advance(60);
            store.disconnect(id, id);
            settle(store);
        }
        var beforeMidnight = clock.instant().plusSeconds(86400 - 61);
        Clock midnight = new Clock() {
            private Instant next = beforeMidnight;
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return Clock.fixed(next, zone); }
            @Override public Instant instant() {
                Instant now = next;
                next = beforeMidnight.plusSeconds(1);
                return now;
            }
        };
        try (var reader = new MariaDbActivityStore(repository.dataSource(), config, midnight, NOPLogger.NOP_LOGGER)) {
            var page = reader.ranking("-today", 0, 10, id).toCompletableFuture().join();
            assertEquals(1, page.total());
            assertEquals(60000, page.entries().getFirst().millis());
            assertEquals(page.self(), page.entries().getFirst());
            assertEquals(0, reader.ranking("-today", 0, 10, id).toCompletableFuture().join().total());
        }
    }

    @Test
    void oversizedPageKeepsTotalAndOwnRank() throws Exception {
        UUID id = UUID.randomUUID();
        try (var store = store()) {
            store.connect(id, "Alice", "lobby", id);
            clock.advance(1);
            var page = store.ranking(null, Integer.MAX_VALUE, 10, id).toCompletableFuture().join();
            assertTrue(page.entries().isEmpty());
            assertEquals(1, page.total());
            assertEquals(1, page.self().rank());
        }
    }

    @Test
    void checkpointsBetweenMillisecondsKeepLifetimeAndCalendarTimeAligned() throws Exception {
        UUID id = UUID.randomUUID();
        try (var store = store()) {
            store.connect(id, "Alice", "lobby", id);
            settle(store);
            clock.advance(Duration.ofNanos(500_500_000));
            store.checkpoint();
            settle(store);
            clock.advance(Duration.ofNanos(499_500_000));
            store.disconnect(id, id);
            settle(store);
            assertEquals(1000, view(store, "Alice").totalMillis());
            assertEquals(1000, store.ranking("-today", 0, 10, id).toCompletableFuture().join().self().millis());
        }
    }

    @Test
    void dailyRetentionDoesNotRemoveLifetimeTotals() throws Exception {
        var id = UUID.randomUUID();
        try (var store = store()) {
            store.connect(id, "Alice", "lobby", id);
            clock.advance(60);
            store.checkpoint();
            settle(store);
            clock.advance(40 * 86400);
            store.disconnect(id, id);
            store.checkpoint();
            settle(store);
            assertEquals(40L * 86400000 + 60000, view(store, "Alice").totalMillis());
            try (Connection connection = repository.dataSource().getConnection();
                 Statement statement = connection.createStatement();
                 var result = statement.executeQuery("SELECT COUNT(*) FROM " + config.tablePrefix + "_playtime_days")) {
                assertTrue(result.next());
                assertEquals(31, result.getInt(1));
            }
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
            var stats = new dev.tkkr.moonbase.utility.PlayerStats(2, 10, 20, 200, 157);
            one.sample(player, session, "lobby", stats);
            one.sample(player, new Object(), "lobby", null);
            one.sample(player, session, "other", null);
            one.hidden(player, true);
            one.sample(player, session, "lobby", null);
            Instant vanished = clock.instant();
            clock.advance(30);
            one.connect(player, "Alice", "private", session, true);
            one.checkpoint();
            settle(one);
            var remote = two.find(player).toCompletableFuture().join();
            assertTrue(remote.hidden());
            var frozen = remote.view().lastVisible();
            assertEquals(vanished, frozen.lastSeen());
            assertEquals(stats, frozen.stats());
            assertEquals(12000L, two.ranking("-today", 0, 10, player).toCompletableFuture().join().self().millis());
            assertEquals(12000L, one.ranking(null, 0, 10, player).toCompletableFuture().join().self().millis());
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
    void hiddenReplacementFreezesTheSessionBeforeItsLateDisconnect() throws Exception {
        UUID id = UUID.randomUUID();
        try (var one = store(); var two = store()) {
            one.connect(id, "Alice", "lobby", id);
            settle(one);
            clock.advance(7);
            var logout = clock.instant();
            one.connect(id, "Alice", "private", new Object(), true);
            one.disconnect(id, id);
            settle(one);
            var visible = view(two, "Alice").lastVisible();
            assertEquals(logout, visible.lastSeen());
            assertEquals(Map.of("lobby", 7000L), visible.serverMillis());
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
}
