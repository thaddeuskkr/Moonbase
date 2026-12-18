package dev.tkkr.moonbase.utility;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/**
 * Offline mail. Velocity keeps it for a linked network, in MariaDB when it is in use, and standalone backends keep
 * their own. Sending and reading drop expired letters first.
 */
public interface MailStore extends AutoCloseable {
    /** A stored message. {@code text} is the sender's plain text, shown as a literal placeholder. */
    record Letter(UUID id, UUID recipient, UUID sender, String senderName, Instant sent, String text, boolean read) {
        public Letter {
            java.util.Objects.requireNonNull(id, "id");
            java.util.Objects.requireNonNull(recipient, "recipient");
            java.util.Objects.requireNonNull(sender, "sender");
            java.util.Objects.requireNonNull(senderName, "senderName");
            java.util.Objects.requireNonNull(sent, "sent");
            java.util.Objects.requireNonNull(text, "text");
        }
    }

    /** The outcome of {@link #send}. */
    enum Delivery {
        SENT,
        /** The mailbox already holds {@link UtilitySettings.Mail#maxMessages()} letters. */
        MAILBOX_FULL,
        /** The mailbox already holds {@link UtilitySettings.Mail#maxPerSender()} letters from this sender. */
        SENDER_LIMIT
    }

    /** Stores {@code letter} unless the recipient's mailbox is at one of its limits. */
    CompletionStage<Delivery> send(Letter letter, UtilitySettings.Mail limits);

    /** Completes with the recipient's letters, oldest first. */
    CompletionStage<List<Letter>> mailbox(UUID recipient, UtilitySettings.Mail limits);

    /** Marks the recipient's letters with these IDs as read. */
    CompletionStage<Void> markRead(UUID recipient, Collection<UUID> letters);

    /** Deletes the recipient's letters with these IDs and completes with how many it deleted. */
    CompletionStage<Integer> delete(UUID recipient, Collection<UUID> letters);

    /** Completes with the number of unread letters the recipient has. */
    CompletionStage<Integer> unread(UUID recipient, UtilitySettings.Mail limits);

    @Override
    void close();

    /** The oldest send time a letter may have and still be kept, or null when letters never expire. */
    static Instant cutoff(Instant now, UtilitySettings.Mail limits) {
        // Both stores persist timestamps in milliseconds. Reopening a mailbox must not change the expiry boundary.
        return limits.expiryDays() == 0 ? null
                : Instant.ofEpochMilli(now.toEpochMilli()).minus(Duration.ofDays(limits.expiryDays()));
    }
}
