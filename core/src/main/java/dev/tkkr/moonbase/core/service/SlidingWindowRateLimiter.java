package dev.tkkr.moonbase.core.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.UUID;

public final class SlidingWindowRateLimiter {
    private final int maximum;
    private final Duration window;
    private final LinkedHashMap<UUID, ArrayDeque<Instant>> attempts = new LinkedHashMap<>();

    public SlidingWindowRateLimiter(int maximum, Duration window) {
        this.maximum = maximum;
        this.window = window;
    }

    public synchronized boolean tryAcquire(UUID playerId, Instant now) {
        if (maximum <= 0) return false;
        Instant cutoff = now.minus(window);
        // Offline senders have no disconnect event. Order by the last accepted message so
        // pruning idle players only touches expired entries and the first live one.
        while (!attempts.isEmpty() && !attempts.firstEntry().getValue().getLast().isAfter(cutoff)) {
            attempts.pollFirstEntry();
        }
        var timestamps = attempts.get(playerId);
        if (timestamps == null) {
            timestamps = new ArrayDeque<>();
        } else {
            while (!timestamps.isEmpty() && !timestamps.getFirst().isAfter(cutoff)) timestamps.removeFirst();
            if (timestamps.size() >= maximum) return false;
            // Two asynchronous senders can sample the clock before acquiring the lock in reverse order.
            if (!timestamps.isEmpty() && now.isBefore(timestamps.getLast())) now = timestamps.getLast();
        }
        timestamps.addLast(now);
        attempts.putLast(playerId, timestamps);
        return true;
    }

    public synchronized void remove(UUID playerId) {
        attempts.remove(playerId);
    }
}
