package dev.tkkr.moonbase.velocity.transport;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;

public final class RecentMessageIds {
    private final LinkedHashMap<UUID, Instant> seen = new LinkedHashMap<>();
    private final Duration retention;
    private final Clock clock;
    private final int maximumEntries;

    public RecentMessageIds(Duration retention, Clock clock) {
        this(retention, clock, 10_000);
    }

    RecentMessageIds(Duration retention, Clock clock, int maximumEntries) {
        if (retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException("retention must be positive");
        }
        if (maximumEntries < 1) {
            throw new IllegalArgumentException("maximumEntries must be positive");
        }
        this.retention = retention;
        this.clock = clock;
        this.maximumEntries = maximumEntries;
    }

    public synchronized boolean first(UUID messageId) {
        Instant now = clock.instant();
        Instant cutoff = now.minus(retention);
        while (!seen.isEmpty() && !seen.firstEntry().getValue().isAfter(cutoff)) {
            seen.pollFirstEntry();
        }
        if (seen.putIfAbsent(messageId, now) != null) {
            return false;
        }
        if (seen.size() > maximumEntries) {
            seen.pollFirstEntry();
        }
        return true;
    }
}
