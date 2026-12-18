package dev.tkkr.moonbase.utility;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeleportRequestsTest {
    private final TeleportRequests requests = new TeleportRequests(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final UUID host = UUID.randomUUID();

    @Test
    void aReplacedRequestCannotConsumeItsReplacementEvenAtTheSameInstant() {
        var first = requests.create(alice, host, false, 60);
        var second = requests.create(alice, host, false, 60);
        assertFalse(requests.take(first));
        assertTrue(requests.take(second));
        assertFalse(requests.take(second));
    }

    @Test
    void newestComesFirstEvenIfTheTimeoutWasShortened() {
        var older = requests.create(alice, host, false, 60);
        var latest = requests.create(bob, host, true, 10);
        assertEquals(List.of(latest, older), requests.incoming(host));
        requests.create(alice, bob, false, 0);
        assertTrue(requests.incoming(bob).isEmpty());
        assertEquals(List.of(older), requests.cancel(alice, null));
        requests.disconnect(bob);
        assertTrue(requests.incoming(host).isEmpty());
    }
}
