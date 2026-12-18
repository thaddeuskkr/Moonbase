package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.MutableClock;
import dev.tkkr.moonbase.utility.MailStore;
import dev.tkkr.moonbase.utility.UtilitySettings;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MariaDbMailStoreIntegrationTest extends MariaDbIntegrationTest {
    @Test
    void proxiesShareTheLastMailboxSlotEvenOnFirstDelivery() throws Exception {
        var clock = new MutableClock(Instant.EPOCH);
        var limits = new UtilitySettings.Mail(1, 1, 1, 0);
        // Warm both connections so pool creation does not serialize the first concurrent deliveries.
        try (var one = repository.dataSource().getConnection(); var two = repository.dataSource().getConnection()) {
            assertEquals(java.sql.Connection.TRANSACTION_REPEATABLE_READ, one.getTransactionIsolation());
            assertEquals(one.getTransactionIsolation(), two.getTransactionIsolation());
        }
        UUID recipient = UUID.randomUUID();
        var first = new MailStore.Letter(UUID.randomUUID(), recipient, UUID.randomUUID(), "Alice", clock.instant(), "one", false);
        var second = new MailStore.Letter(UUID.randomUUID(), recipient, UUID.randomUUID(), "Bob", clock.instant(), "two", false);
        try (var one = new MariaDbMailStore(repository.dataSource(), config, clock);
             var two = new MariaDbMailStore(repository.dataSource(), config, clock)) {
            var a = one.send(first, limits).toCompletableFuture();
            var b = two.send(second, limits).toCompletableFuture();
            var sent = a.join() == MailStore.Delivery.SENT ? first : second;
            assertEquals(MailStore.Delivery.SENT, (sent == first ? a : b).join());
            assertEquals(MailStore.Delivery.MAILBOX_FULL, (sent == first ? b : a).join());
            clock.advance(Duration.ofDays(1).plusNanos(1));
            assertEquals(List.of(sent), two.mailbox(recipient, limits).toCompletableFuture().join());
            clock.advance(Duration.ofMillis(1));
            assertEquals(0, one.unread(recipient, limits).toCompletableFuture().join());
        }
    }
}
