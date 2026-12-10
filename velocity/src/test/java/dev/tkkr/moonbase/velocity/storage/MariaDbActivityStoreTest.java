package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.velocity.storage.MariaDbActivityStore.Row;
import dev.tkkr.moonbase.velocity.storage.MariaDbActivityStore.Stored;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static dev.tkkr.moonbase.velocity.storage.MariaDbActivityStore.STALE_MILLIS;
import static dev.tkkr.moonbase.velocity.storage.MariaDbActivityStore.replaces;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MariaDbActivityStoreTest {
    private static final UUID PLAYER = UUID.randomUUID();
    private static final UUID OURS = UUID.randomUUID();
    private static final UUID THEIRS = UUID.randomUUID();

    private static Row heartbeat(long seen) {
        return new Row(PLAYER, "Alice", "lobby", seen, true, false, OURS);
    }

    private static Row departure(long seen) {
        return new Row(PLAYER, "Alice", "lobby", seen, false, false, OURS);
    }

    @Test
    void writesNewRecordsAndUpdatesItsOwnSession() {
        assertTrue(replaces(null, heartbeat(1_000)));
        assertTrue(replaces(null, departure(1_000)));
        assertTrue(replaces(new Stored(OURS, true, 5_000), departure(1_000)));
    }

    @Test
    void newerSessionOnAnotherProxyTakesOver() {
        assertTrue(replaces(new Stored(THEIRS, true, 1_000), heartbeat(2_000)));
        assertFalse(replaces(new Stored(THEIRS, true, 3_000), heartbeat(2_000)));
    }

    @Test
    void lateDisconnectDoesNotEndNewerSessionOnAnotherProxy() {
        assertFalse(replaces(new Stored(THEIRS, true, 1_000), departure(2_000)));
        assertFalse(replaces(new Stored(THEIRS, true, 1_000), departure(1_000 + STALE_MILLIS)));
    }

    @Test
    void disconnectReplacesAbandonedOrOlderOfflineRecords() {
        assertTrue(replaces(new Stored(THEIRS, true, 1_000), departure(1_001 + STALE_MILLIS)));
        assertTrue(replaces(new Stored(THEIRS, false, 1_000), departure(2_000)));
        assertFalse(replaces(new Stored(THEIRS, false, 3_000), departure(2_000)));
    }
}
