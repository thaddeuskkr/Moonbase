package dev.tkkr.moonbase.velocity.link;

import dev.tkkr.moonbase.link.BackendCompatibility;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Decides whether a player may teleport from one server to another before Velocity starts the switch. A switch that
 * fails partway can leave the client on the title screen, so every check happens first: the operator's
 * {@link CrossServerRules}, then whether the destination needs modded content the player's client may lack, then
 * whether the destination accepts the client's game version.
 */
public final class CrossServerCheck {
    /** Why a teleport between servers is refused. */
    public enum Outcome {
        ALLOWED, DISABLED, OUTGOING, INCOMING, GROUP, VERSION, CONTENT, UNKNOWN, UNAVAILABLE
    }

    /** The outcome, and for {@link Outcome#CONTENT} the namespaces the client may be missing. */
    public record Verdict(Outcome outcome, Map<String, String> missing) {
        static final Verdict ALLOW = new Verdict(Outcome.ALLOWED, Map.of());

        static Verdict of(Outcome outcome) {
            return new Verdict(outcome, Map.of());
        }

        public boolean allowed() {
            return outcome == Outcome.ALLOWED;
        }
    }

    private record Cached(Instant expires, CompletableFuture<Integer> protocol) {
    }

    /** How long a destination's answer to a ping stays trusted. */
    static final Duration PING_CACHE = Duration.ofSeconds(30);
    private final Supplier<CrossServerRules> rules;
    private final Function<String, BackendCompatibility> reports;
    private final BiFunction<String, Integer, CompletableFuture<Integer>> ping;
    private final Clock clock;
    private final Map<String, Cached> pings = new ConcurrentHashMap<>();

    /**
     * @param reports each linked server's latest compatibility report, or null
     * @param ping    pings a server as a client of a protocol version and completes with the protocol it reports,
     *                failing when the server does not answer
     */
    public CrossServerCheck(Supplier<CrossServerRules> rules, Function<String, BackendCompatibility> reports,
                            BiFunction<String, Integer, CompletableFuture<Integer>> ping, Clock clock) {
        this.rules = rules;
        this.reports = reports;
        this.ping = ping;
        this.clock = clock;
    }

    /**
     * Checks a teleport of a client on {@code protocol} from {@code origin} to {@code destination}. {@code bypass}
     * skips the operator's rules but never the compatibility checks. A teleport within one server is always allowed.
     */
    public CompletableFuture<Verdict> check(int protocol, String origin, String destination, boolean bypass) {
        if (origin.equalsIgnoreCase(destination)) {
            return CompletableFuture.completedFuture(Verdict.ALLOW);
        }
        CrossServerRules current = rules.get();
        CrossServerRules.Refusal refusal = bypass ? null : current.check(origin, destination);
        if (refusal != null) {
            return CompletableFuture.completedFuture(Verdict.of(switch (refusal) {
                case DISABLED -> Outcome.DISABLED;
                case OUTGOING -> Outcome.OUTGOING;
                case INCOMING -> Outcome.INCOMING;
                case GROUP -> Outcome.GROUP;
            }));
        }
        if (!current.checkCompatibility()) {
            return CompletableFuture.completedFuture(Verdict.ALLOW);
        }
        BackendCompatibility from = reports.apply(origin);
        BackendCompatibility to = reports.apply(destination);
        if (from == null || to == null) {
            return CompletableFuture.completedFuture(Verdict.of(Outcome.UNKNOWN));
        }
        Map<String, String> missing = to.missingFrom(from);
        if (!missing.isEmpty()) {
            return CompletableFuture.completedFuture(new Verdict(Outcome.CONTENT, missing));
        }
        return protocol(destination, protocol).handle((reported, failure) -> failure != null
                ? Verdict.of(Outcome.UNAVAILABLE)
                : reported == protocol ? Verdict.ALLOW : Verdict.of(Outcome.VERSION));
    }

    /** Pings {@code server} as a client of {@code protocol}, reusing a recent answer. Failures are not kept. */
    private CompletableFuture<Integer> protocol(String server, int protocol) {
        String key = server.toLowerCase(java.util.Locale.ROOT) + "@" + protocol;
        Instant now = clock.instant();
        Cached cached = pings.get(key);
        if (cached != null && now.isBefore(cached.expires())
                && !cached.protocol().isCompletedExceptionally()) {
            return cached.protocol();
        }
        pings.values().removeIf(entry -> !now.isBefore(entry.expires()));
        CompletableFuture<Integer> answer;
        try {
            answer = ping.apply(server, protocol);
        } catch (RuntimeException failure) {
            answer = CompletableFuture.failedFuture(failure);
        }
        pings.put(key, new Cached(now.plus(PING_CACHE), answer));
        CompletableFuture<Integer> stored = answer;
        answer.whenComplete((ignored, failure) -> {
            if (failure != null) {
                pings.remove(key, new Cached(now.plus(PING_CACHE), stored));
            }
        });
        return answer;
    }
}
