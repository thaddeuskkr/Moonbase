package dev.tkkr.moonbase.utility;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class TeleportRequests {
    private record Pair(UUID sender, UUID target) {
    }

    public record Request(UUID sender, UUID target, boolean here, Instant expires) {
    }

    private final LinkedHashMap<Pair, Request> pending = new LinkedHashMap<>();
    private Instant nextExpiry = Instant.MAX;

    public static final String BYPASS = "moonbase.bypass.tpa_cooldown";
    public static final String COOLDOWN = "<red>You must wait <seconds> more second(s) before sending another teleport request.</red>";

    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Clock clock;

    public TeleportRequests(Clock clock) {
        this.clock = clock;
    }

    /** Reserves one send, including a whole /tpaall, or returns the remaining wait rounded up. */
    public synchronized long reserve(UUID sender, int seconds) {
        if (seconds == 0) {
            return 0;
        }
        long now = clock.millis();
        long remaining = cooldowns.getOrDefault(sender, now) - now;
        if (remaining > 0) {
            return (remaining + 999) / 1000;
        }
        if (cooldowns.size() >= 256) {
            cooldowns.values().removeIf(until -> until <= now);
        }
        cooldowns.put(sender, now + seconds * 1000L);
        return 0;
    }

    public synchronized Request create(UUID sender, UUID target, boolean here, int timeoutSeconds) {
        Instant now = clock.instant();
        expire(now);
        Request request = new Request(sender, target, here, now.plusSeconds(timeoutSeconds));
        pending.putLast(new Pair(sender, target), request);
        if (request.expires().isBefore(nextExpiry)) nextExpiry = request.expires();
        return request;
    }

    public synchronized List<Request> incoming(UUID target) {
        expire(clock.instant());
        return pending.reversed().values().stream().filter(request -> request.target().equals(target)).toList();
    }

    public synchronized List<Request> cancel(UUID sender, UUID target) {
        expire(clock.instant());
        if (target != null) {
            Request removed = pending.remove(new Pair(sender, target));
            return removed == null ? List.of() : List.of(removed);
        }
        var cancelled = pending.values().stream().filter(request -> request.sender().equals(sender)).toList();
        cancelled.forEach(request -> pending.remove(new Pair(sender, request.target())));
        return cancelled;
    }

    public synchronized boolean take(Request request) {
        Pair pair = new Pair(request.sender(), request.target());
        // Two sends can have identical values. Only the request the recipient saw may consume this slot.
        if (pending.get(pair) != request) return false;
        pending.remove(pair);
        return request.expires().isAfter(clock.instant());
    }

    public synchronized void disconnect(UUID player) {
        pending.keySet().removeIf(pair -> pair.sender().equals(player) || pair.target().equals(player));
    }

    // A /tpaall fan-out should not scan every pending request once per recipient.
    private void expire(Instant now) {
        if (now.isBefore(nextExpiry)) return;
        nextExpiry = Instant.MAX;
        var iterator = pending.values().iterator();
        while (iterator.hasNext()) {
            Instant expires = iterator.next().expires();
            if (!expires.isAfter(now)) iterator.remove();
            else if (expires.isBefore(nextExpiry)) nextExpiry = expires;
        }
    }
}
