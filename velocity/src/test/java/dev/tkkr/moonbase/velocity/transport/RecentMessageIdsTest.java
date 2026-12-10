package dev.tkkr.moonbase.velocity.transport;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecentMessageIdsTest {
    @Test
    void rejectsDuplicatesAndEvictsTheOldestEntryAtTheBound() {
        MutableClock clock = new MutableClock(Instant.parse("2026-07-20T10:00:00Z"));
        RecentMessageIds ids = new RecentMessageIds(Duration.ofMinutes(1), clock, 2);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID third = UUID.randomUUID();

        assertTrue(ids.first(first));
        assertFalse(ids.first(first));
        assertTrue(ids.first(second));
        assertTrue(ids.first(third));
        assertTrue(ids.first(first));
    }

    @Test
    void acceptsAnIdAgainAfterRetentionExpires() {
        MutableClock clock = new MutableClock(Instant.parse("2026-07-20T10:00:00Z"));
        RecentMessageIds ids = new RecentMessageIds(Duration.ofSeconds(5), clock, 10);
        UUID message = UUID.randomUUID();

        assertTrue(ids.first(message));
        clock.advance(Duration.ofSeconds(6));
        assertTrue(ids.first(message));
    }

    @Test
    void expiresAllIdsAfterConcurrentEvictions() throws Exception {
        MutableClock clock = new MutableClock(Instant.EPOCH);
        RecentMessageIds ids = new RecentMessageIds(Duration.ofSeconds(5), clock, 32);
        int workers = 8;
        int messagesPerWorker = 1_000;
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(workers)) {
            List<Future<?>> tasks = new ArrayList<>();
            for (int worker = 0; worker < workers; worker++) {
                int sender = worker;
                tasks.add(executor.submit(() -> {
                    start.await();
                    for (int message = 0; message < messagesPerWorker; message++) {
                        assertTrue(ids.first(new UUID(sender, message)));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> task : tasks) {
                task.get();
            }
        }

        clock.advance(Duration.ofSeconds(6));
        for (int worker = 0; worker < workers; worker++) {
            for (int message = 0; message < messagesPerWorker; message++) {
                UUID id = new UUID(worker, message);
                assertTrue(ids.first(id), () -> "Expired ID was still present: " + id);
            }
        }
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant current) {
            this.current = current;
        }

        private void advance(Duration duration) {
            current = current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
