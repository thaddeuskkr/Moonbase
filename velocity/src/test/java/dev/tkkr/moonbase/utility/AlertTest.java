package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.MutableClock;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AlertTest {
    @Test
    void durationsAcceptSecondsAndOrderedMinuteSecondUnitsWithinOneDay() {
        for (String value : List.of("190", "190s", "3m10s", "3M10S", "03m010s")) {
            var alert = Alert.parse(("countdown " + value + " red bar Race").split(" "), true);
            assertEquals(190, alert.seconds());
            assertEquals("Race · 3:10", alert.frame(0).title());
            assertEquals("Race · 3:09", alert.frame(1000).title());
            assertNull(alert.frame(190000));
            assertEquals(alert, Alert.decode(alert.encode()));
        }
        assertEquals(86400, Alert.parse("show 1440m blue all Day".split(" "), false).seconds());
        assertEquals("Hello", Alert.parse("show 0s green bar Hello".split(" "), false).frame(999999).title());
        for (String value : List.of("", "0", "0m0s", "-1", "1.5m", "2s3m", "m", "5m3", "5m1m", "1h", "2ss",
                "1440m1s", "86401", "999999999999999s", "71582789m", "1m2147483647s")) {
            assertNull(Alert.parse(new String[]{"countdown", value, "blue", "all", "Test"}, true), value);
        }
    }

    @Test
    void scopedAlertsRoundTripWithoutWideningToAllServers() {
        var args = "server Lobby,SMP,LOBBY show 5m red bar,chat Hello there".split(" ");
        assertNull(Alert.parse(args, false));
        var alert = Alert.parse(args, true);
        assertEquals(List.of("lobby", "smp"), alert.servers());
        assertTrue(alert.reaches("Lobby"));
        assertTrue(alert.reaches("sMp"));
        assertFalse(alert.reaches("creative"));
        assertFalse(alert.reaches(null));
        assertEquals(alert, Alert.decode(alert.encode()));
        assertTrue(alert.encode().startsWith("server "));
        for (String invalid : List.of("server , show 5m red all Hi", "server smp, show 5 red bar Hi",
                "server lobby stop", "server smp list", "server smp show 5 red all", "stop all now", "stop bad")) {
            assertNull(Alert.parse(invalid.split(" "), true), invalid);
        }
        assertEquals(Alert.STOP, Alert.decode("stop all"));
        var stop = Alert.decode("stop 1234ABCD5678");
        assertEquals("1234abcd5678", stop.stopId());
        assertEquals(stop, Alert.decode(stop.encode()));
    }

    @Test
    void lateClearLeavesNewerBarsAloneAndExpiryRemovesOnlyItsOwnBar() {
        var clock = new MutableClock(Instant.EPOCH);
        var frames = new HashMap<String, Alert.Frame>();
        var alerts = new ActiveAlerts(clock, (id, alert, frame) -> {
            if (frame == null) frames.remove(id);
            else frames.put(id, frame);
        });
        var persistent = Alert.decode("show 0 green bar Hello");
        alerts.apply("old", persistent, Instant.EPOCH);
        clock.advance(5);
        alerts.apply("new", persistent, clock.instant());
        alerts.apply("timer", Alert.decode("countdown 3s blue bar Race"), clock.instant().minusSeconds(1));
        alerts.apply("chat", Alert.decode("show 10 red chat Enjoy"), clock.instant());
        assertEquals("Race · 0:02", frames.get("timer").title());
        alerts.apply("clear", Alert.STOP, Instant.EPOCH.plusSeconds(3));
        assertEquals(List.of("new", "timer"), alerts.ids());
        assertFalse(frames.containsKey("old"));
        clock.advance(2);
        assertEquals(List.of("new"), alerts.ids());
        alerts.tick();
        assertEquals(List.of("new"), List.copyOf(frames.keySet()));
        alerts.clear();
        assertTrue(frames.isEmpty());
    }
}
