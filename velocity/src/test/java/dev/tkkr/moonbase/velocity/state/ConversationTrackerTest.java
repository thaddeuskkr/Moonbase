package dev.tkkr.moonbase.velocity.state;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConversationTrackerTest {
    @Test
    void delayedRecipientDeliveryCannotOverwriteTheSendersNewerTarget() {
        var tracker = new ConversationTracker();
        UUID sender = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var recipients = Set.of(sender, first);

        tracker.delivered(sender, sender, recipients);
        assertEquals(first, tracker.partner(sender).orElseThrow());
        assertTrue(tracker.partner(first).isEmpty());
        tracker.delivered(second, sender, recipients);
        assertTrue(tracker.partner(second).isEmpty());

        tracker.delivered(sender, sender, Set.of(sender, second));
        tracker.delivered(first, sender, recipients);
        assertEquals(sender, tracker.partner(first).orElseThrow());
        assertEquals(second, tracker.partner(sender).orElseThrow());
    }
}
