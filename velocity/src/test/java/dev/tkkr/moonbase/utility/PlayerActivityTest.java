package dev.tkkr.moonbase.utility;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerActivityTest {
    @TempDir Path directory;

    @Test
    void longSessionsKeepLifetimeButOnlyRecentDays() throws Exception {
        var clock = new MutableClock();
        var file = directory.resolve("activity.properties");
        var activity = new PlayerActivity(file, clock);
        UUID id = UUID.randomUUID();
        activity.connect(id, "Alice", "lobby", id);
        clock.advance(Duration.ofDays(365).toSeconds() + 1);
        assertEquals(31, activity.find(id).days().size());
        activity.hidden(id, true);
        clock.advance(Duration.ofDays(40).toSeconds());
        activity.disconnect(id, id);
        activity.flush();
        var view = new PlayerActivity(file, clock).find(id);
        assertEquals(Duration.ofDays(405).toMillis() + 1000, view.totalMillis());
        assertEquals(31, view.days().size());
        assertTrue(view.lastVisible().days().isEmpty());
        assertEquals(Duration.ofDays(365).toMillis() + 1000, view.lastVisible().totalMillis());
    }

    @Test
    void relativeTimeUsesTheLargestWholeUnit() {
        assertEquals("just now", ActivityCommands.relative(Duration.ofSeconds(-1)));
        assertEquals("5 seconds ago", ActivityCommands.relative(Duration.ofSeconds(5)));
        assertEquals("1 minute ago", ActivityCommands.relative(Duration.ofSeconds(119)));
        assertEquals("1 hour ago", ActivityCommands.relative(Duration.ofMinutes(61)));
        assertEquals("3 days ago", ActivityCommands.relative(Duration.ofHours(73)));
    }

    @Test
    void splitsBackendPlaytimeAndPersistsLogout() throws Exception {
        var clock = new MutableClock();
        var file = directory.resolve("activity.properties");
        var activity = new PlayerActivity(file, clock);
        UUID player = UUID.randomUUID();
        Object session = new Object();

        activity.connect(player, "Alice", "lobby", session);
        clock.advance(8);
        activity.connect(player, "Alice", "survival.one", session);
        clock.advance(12);
        activity.connect(player, "Alice", "survival.one", session);
        clock.advance(6);

        var online = activity.find("aLiCe");
        assertTrue(online.online());
        assertEquals("survival.one", online.server());
        assertEquals(Map.of("lobby", 8000L, "survival.one", 18000L), online.serverMillis());

        activity.disconnect(player, session);
        Instant disconnected = clock.instant();
        activity.close();
        clock.advance(3600);
        var stored = new PlayerActivity(file, clock).find(player);
        assertFalse(stored.online());
        assertEquals(disconnected, stored.lastSeen());
        assertEquals(26000, stored.totalMillis());
        assertEquals(online.serverMillis(), stored.serverMillis());
    }

    @Test
    void retainsCheckpointWithoutCountingServerDowntimeOrOldDisconnect() throws Exception {
        var clock = new MutableClock();
        var file = directory.resolve("activity.properties");
        var activity = new PlayerActivity(file, clock);
        UUID player = UUID.randomUUID();
        Object first = new Object();
        Object second = new Object();

        activity.connect(player, "Alice", "lobby", first);
        clock.advance(4);
        activity.connect(player, "AliceNew", "survival", second);
        activity.disconnect(player, first);
        clock.advance(7);
        activity.flush();
        Instant checkpoint = clock.instant();
        clock.advance(3600);

        var restored = new PlayerActivity(file, clock);
        assertNull(restored.find("Alice"));
        assertEquals(11000, restored.find(player).totalMillis());
        assertEquals(checkpoint, restored.find(player).lastSeen());
        restored.connect(player, "AliceNew", "lobby", first);
        clock.advance(2);
        assertEquals(Map.of("lobby", 6000L, "survival", 7000L), restored.find(player).serverMillis());
    }

    @Test
    void commandsRespectPrivacyAndSupportServerSpecificPlaytime() throws Exception {
        var clock = new MutableClock();
        var activity = new PlayerActivity(directory.resolve("activity.properties"), clock);
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        activity.connect(alice, "Alice", "lobby", new Object());
        activity.connect(bob, "Bob", "survival", new Object());
        clock.advance(71);
        var keys = new ArrayList<String>();
        var values = new ArrayList<Map<String, String>>();
        ActivityCommands.Messages messages = (key, fallback, tags) -> {
            keys.add(key);
            values.add(tags);
        };

        var zone = UtilitySettings.DEFAULTS.timezone();
        ActivityCommands.execute(activity, alice, "seen", new String[]{"Bob"}, id -> false, true, zone, messages);
        ActivityCommands.execute(activity, alice, "playtime", new String[]{"Bob"}, id -> true, false, zone, messages);
        ActivityCommands.execute(activity, alice, "playtime", new String[]{"alice", "LOBBY"}, id -> true, false, zone, messages);
        assertEquals(java.util.List.of("activity-unknown", "no-permission", "playtime-server"), keys);
        assertEquals(Map.of("player", "Alice", "server", "lobby", "duration", "1m 11s"), values.getLast());
    }

    @Test
    void serverQueryCombinesCaseVariantsLikeTheLeaderboard() throws Exception {
        var clock = new MutableClock();
        var activity = new PlayerActivity(directory.resolve("activity.properties"), clock);
        UUID id = UUID.randomUUID();
        activity.connect(id, "Alice", "Lobby", id);
        clock.advance(10);
        activity.connect(id, "Alice", "lobby", id);
        clock.advance(20);
        var replies = new ArrayList<String>();
        ActivityCommands.execute(activity, id, "playtime", new String[]{"Alice", "LOBBY"}, other -> true, true,
                ZoneOffset.UTC, (key, fallback, values) -> replies.add(values.get("duration")));
        assertEquals(java.util.List.of("30s"), replies);
        assertEquals(30000, activity.ranking("LOBBY", 0, 10, id).self().millis());
    }

    @Test
    void displayZoneChangesTheCalendarDateAndOffsetButNotElapsedTime() {
        var instant = Instant.parse("2026-07-01T02:15:00Z");
        var id = UUID.randomUUID();
        var offline = new PlayerActivity.View(id, "Alice", "lobby", instant, false, Map.of(), false, null);
        var zone = ZoneId.of("America/New_York");
        var replies = new ArrayList<String>();
        ActivityCommands.respond(offline, id, "seen", new String[]{"Alice"}, ignored -> true, true, zone,
                (key, fallback, values) -> {
                    replies.add(key);
                    assertEquals("2026-06-30 22:15:00", values.get("time"));
                    assertEquals("2026-06-30T22:15:00-04:00", values.get("date"));
                    assertEquals("America/New_York", values.get("timezone"));
                    assertEquals("1 minute ago", values.get("relative"));
                }, instant.plusSeconds(60));
        assertEquals(java.util.List.of("seen-offline"), replies);
    }

    @Test
    void hiddenActivityStaysAtThePublicLogoutAcrossSwitchesAndRestart() throws Exception {
        var clock = new MutableClock();
        var file = directory.resolve("activity.properties");
        var activity = new PlayerActivity(file, clock);
        UUID viewer = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        Object session = new Object();
        activity.connect(bob, "Bob", "lobby", session);
        clock.advance(71);
        activity.hidden(bob, true);
        var visible = Map.of("player", "Bob", "server", "lobby", "duration", "1m 11s",
                "date", clock.instant().toString());
        clock.advance(30);
        activity.connect(bob, "Bob", "private", session, true);
        clock.advance(60);
        activity.flush();
        for (String command : java.util.List.of("seen", "whois")) {
            var replies = new ArrayList<String>();
            ActivityCommands.execute(activity, viewer, command, new String[]{"Bob"}, id -> false, true,
                    UtilitySettings.DEFAULTS.timezone(), (key, fallback, values) -> {
                        replies.add(key);
                        visible.forEach((tag, value) -> assertEquals(value, values.get(tag)));
                        assertEquals("1 minute ago", values.get("relative"));
                    });
            ActivityCommands.execute(activity, viewer, command, new String[]{"Bob"}, id -> true, true,
                    UtilitySettings.DEFAULTS.timezone(), (key, fallback, values) -> {
                        replies.add(key);
                        assertEquals("private", values.get("server"));
                    });
            assertEquals(java.util.List.of(command + "-offline", command + "-online"), replies);
        }
        var frozen = activity.find(bob).lastVisible();
        assertEquals(frozen.totalMillis(), activity.ranking("-today", 0, 10, bob).self().millis());
        var profile = new ArrayList<String>();
        ActivityCommands.profile(activity.find(bob), viewer, ignored -> false, "mail"::equals, UtilitySettings.DEFAULTS.timezone(),
                (key, fallback, values) -> profile.add(key), clock.instant());
        assertEquals(java.util.List.of("profile-offline", "profile-mail", "profile-back"), profile);
        activity.close();
        var reopened = new PlayerActivity(file, clock);
        assertEquals(frozen, reopened.find(bob).lastVisible());
        reopened.connect(bob, "Bob", "private", new Object(), true);
        assertEquals(frozen, reopened.find(bob).lastVisible());
        reopened.hidden(bob, false);
        assertNull(reopened.find(bob).lastVisible());
        assertEquals(161000, reopened.find(bob).totalMillis());
    }

    @Test
    void leaderboardRanksByTotalOrServerAndShowsTheReadersOwnPlace() throws Exception {
        var clock = new MutableClock();
        var activity = new PlayerActivity(directory.resolve("activity.properties"), clock);
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID carol = UUID.randomUUID();
        Object aliceSession = new Object();
        Object carolSession = new Object();
        activity.connect(bob, "Bob", "survival", new Object());
        activity.connect(carol, "Carol", "survival", carolSession);
        clock.advance(20);
        activity.connect(alice, "Alice", "lobby", aliceSession);
        clock.advance(10);
        activity.connect(alice, "Alice", "survival", aliceSession);
        activity.disconnect(carol, carolSession);
        clock.advance(60);

        var total = activity.ranking(null, 0, 2, carol);
        assertEquals(3, total.total());
        assertEquals(java.util.List.of("Bob", "Alice"), total.entries().stream().map(PlayerActivity.Ranked::name).toList());
        assertEquals(90_000, total.entries().getFirst().millis());
        assertEquals(new PlayerActivity.Ranked(3, carol, "Carol", 30_000), total.self());

        var survival = activity.ranking("SURVIVAL", 1, 5, alice);
        assertEquals("survival", survival.server());
        assertEquals(3, survival.total());
        assertEquals(java.util.List.of(2, 3), survival.entries().stream().map(PlayerActivity.Ranked::rank).toList());
        assertEquals(new PlayerActivity.Ranked(2, alice, "Alice", 60_000), survival.self());
        assertNull(activity.ranking("creative", 0, 5, alice).self());

        var keys = new ArrayList<String>();
        var values = new ArrayList<Map<String, String>>();
        ActivityCommands.Messages messages = (key, fallback, tags) -> {
            keys.add(key);
            values.add(tags);
        };
        var query = ActivityCommands.top(new String[]{"2"}, messages);
        assertEquals(new ActivityCommands.TopQuery(null, 2), query);
        ActivityCommands.respondTop(activity.ranking(null, query.offset(2), 2, alice), query, 2, messages);
        assertEquals(java.util.List.of("playtime-top-header", "playtime-top-entry", "playtime-top-self",
                "playtime-top-previous"), keys);
        assertEquals(Map.of("command", "/playtimetop 1"), values.removeLast());
        assertEquals(Map.of("rank", "2", "player", "Alice", "duration", "1m 10s", "count", "3"), values.getLast());

        keys.clear();
        query = ActivityCommands.top(new String[]{"survival"}, messages);
        ActivityCommands.respondTop(activity.ranking("survival", 0, 2, bob), query, 2, messages);
        assertEquals(java.util.List.of("playtime-top-header-server", "playtime-top-entry-self", "playtime-top-entry",
                "playtime-top-next"), keys);
        assertEquals(Map.of("command", "/playtimetop survival 2"), values.getLast());

        keys.clear();
        ActivityCommands.respondTop(activity.ranking(null, 10, 2, bob), new ActivityCommands.TopQuery(null, 6), 2,
                messages);
        ActivityCommands.respondTop(activity.ranking("creative", 0, 2, bob),
                new ActivityCommands.TopQuery("creative", 1), 2, messages);
        assertNull(ActivityCommands.top(new String[]{"lobby", "0"}, messages));
        assertNull(ActivityCommands.top(new String[]{"a", "b", "c"}, messages));
        assertEquals(java.util.List.of("playtime-top-page-missing", "playtime-unknown-server", "playtime-top-usage",
                "playtime-top-usage"), keys);
    }

    @Test
    void aSwitchBetweenMillisecondsKeepsLifetimeAndDailyTimeAligned() throws Exception {
        var clock = new MutableClock();
        var activity = new PlayerActivity(directory.resolve("activity.properties"), clock);
        UUID id = UUID.randomUUID();
        activity.connect(id, "Alice", "one", id);
        clock.instant = clock.instant.plusNanos(500_500_000);
        activity.connect(id, "Alice", "two", id);
        clock.instant = clock.instant.plusNanos(499_500_000);
        activity.disconnect(id, id);
        assertEquals(1000, activity.find(id).totalMillis());
        assertEquals(1000, activity.ranking("-today", 0, 10, id).self().millis());
    }

    @Test
    void dailyWindowsSplitAtUtcMidnightAndSurviveRestart() throws Exception {
        var clock = new MutableClock();
        clock.instant = Instant.parse("2026-11-30T23:59:50Z");
        Path file = directory.resolve("days.properties");
        var activity = new PlayerActivity(file, clock);
        UUID id = UUID.randomUUID();
        Object session = new Object();
        activity.connect(id, "Alice", "one", session);
        clock.advance(20);
        activity.connect(id, "Alice", "two", session);
        clock.advance(5);
        activity.flush();
        for (var store : java.util.List.of(activity, new PlayerActivity(file, clock))) {
            assertEquals(25000, store.find(id).totalMillis());
            assertEquals(15000, store.ranking("-today", 0, 10, id).self().millis());
            assertEquals(25000, store.ranking("-week", 0, 10, id).self().millis());
            assertEquals(15000, store.ranking("-month", 0, 10, id).self().millis());
        }
    }

    private static final class MutableClock extends Clock {
        private Instant instant = Instant.parse("2026-12-10T00:00:00Z");

        void advance(long seconds) {
            instant = instant.plus(Duration.ofSeconds(seconds));
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant, zone);
        }

        @Override public Instant instant() { return instant; }
    }
}
