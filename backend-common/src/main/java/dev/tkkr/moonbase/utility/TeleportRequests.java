package dev.tkkr.moonbase.utility;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class TeleportRequests {
    private record Pair(UUID sender, UUID target) {
    }

    public record Request(UUID sender, UUID target, boolean here, Instant expires) {
    }

    private final ConcurrentHashMap<Pair, Request> pending = new ConcurrentHashMap<>();
    public static final String BYPASS = "moonbase.bypass.tpa_cooldown";
    public static final String COOLDOWN = "<red>You must wait <seconds> more second(s) before sending another teleport request.</red>";

    private final java.util.Map<UUID, Long> cooldowns = new java.util.HashMap<>();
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

    public Request create(UUID sender, UUID target, boolean here, int timeoutSeconds) {
        expire();
        Request request = new Request(sender, target, here, clock.instant().plusSeconds(timeoutSeconds));
        pending.put(new Pair(sender, target), request);
        return request;
    }

    public List<Request> incoming(UUID target) {
        expire();
        return pending.values().stream().filter(request -> request.target().equals(target))
                .sorted(Comparator.comparing(Request::expires).reversed()).toList();
    }

    public List<Request> cancel(UUID sender, UUID target) {
        expire();
        return pending.values().stream().filter(request -> request.sender().equals(sender))
                .filter(request -> target == null || request.target().equals(target))
                .filter(this::take).toList();
    }

    public boolean take(Request request) {
        return pending.remove(new Pair(request.sender(), request.target()), request)
                && request.expires().isAfter(clock.instant());
    }

    public void disconnect(UUID player) {
        pending.keySet().removeIf(pair -> pair.sender().equals(player) || pair.target().equals(player));
    }

    private void expire() {
        Instant now = clock.instant();
        pending.values().removeIf(request -> !request.expires().isAfter(now));
    }
}
