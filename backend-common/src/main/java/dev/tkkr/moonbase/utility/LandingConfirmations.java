package dev.tkkr.moonbase.utility;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** A warning authorizes only the trip that produced it, once, on the same player session. */
public final class LandingConfirmations<P> {
    public static final String PROMPT = "<red>You could die.</red> <click:run_command:\"/moonbase:tpunsafe <code>\">"
            + "<yellow>[Teleport anyway]</yellow></click> <gray>/tpunsafe <code> (<seconds>s)</gray>";
    public static final String EXPIRED = "<red>That teleport is no longer available. Try again.</red>";
    private static final int SECONDS = 30;
    private static final SecureRandom RANDOM = new SecureRandom();
    private record Issued(UUID id, String code) {}
    private record Offer<P>(P player, String code, long expires, Runnable retry) {}

    private final Map<UUID, Offer<P>> pending = new ConcurrentHashMap<>();
    private final Set<Issued> issued = ConcurrentHashMap.newKeySet();
    private final Clock clock;

    public LandingConfirmations(Clock clock) {
        this.clock = clock;
    }

    public String offer(UUID id, P player, Runnable retry) {
        // Keep even replaced or consumed codes reserved until the old warning expires.
        Issued ticket = reserve(id);
        String code = ticket.code();
        var offer = new Offer<>(player, code, clock.millis() + SECONDS * 1000L, retry);
        pending.put(id, offer);
        java.util.concurrent.CompletableFuture.delayedExecutor(SECONDS, java.util.concurrent.TimeUnit.SECONDS)
                .execute(() -> {
                    pending.remove(id, offer);
                    issued.remove(ticket);
                });
        return code;
    }

    private Issued reserve(UUID id) {
        int start = RANDOM.nextInt(9_000);
        for (int offset = 0; offset < 9_000; offset++) {
            var ticket = new Issued(id, Integer.toString(1_000 + (start + offset) % 9_000));
            if (issued.add(ticket)) return ticket;
        }
        throw new IllegalStateException("No free teleport confirmation codes for this player");
    }

    public static Map<String, String> values(String code) {
        return Map.of("code", code, "seconds", Integer.toString(SECONDS));
    }

    public boolean confirm(UUID id, P player, String code) {
        var offer = pending.get(id);
        if (offer == null || offer.player() != player || !offer.code().equals(code)
                || !pending.remove(id, offer) || clock.millis() >= offer.expires()) return false;
        offer.retry().run();
        return true;
    }

    public void clear(UUID id, P player) {
        pending.computeIfPresent(id, (ignored, offer) -> offer.player() == player ? null : offer);
    }
}
