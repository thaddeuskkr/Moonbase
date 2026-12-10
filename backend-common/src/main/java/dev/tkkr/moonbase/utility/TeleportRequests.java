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
    private final Clock clock;

    public TeleportRequests(Clock clock) {
        this.clock = clock;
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
