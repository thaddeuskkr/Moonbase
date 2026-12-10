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

        ActivityCommands.execute(activity, alice, "seen", new String[]{"Bob"}, id -> false, true, messages);
        ActivityCommands.execute(activity, alice, "playtime", new String[]{"Bob"}, id -> true, false, messages);
        ActivityCommands.execute(activity, alice, "playtime", new String[]{"alice", "LOBBY"}, id -> true, false, messages);
        assertEquals(java.util.List.of("activity-unknown", "no-permission", "playtime-server"), keys);
        assertEquals(Map.of("player", "Alice", "server", "lobby", "duration", "1m 11s"), values.getLast());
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
