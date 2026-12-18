package dev.tkkr.moonbase.velocity.link;

import dev.tkkr.moonbase.MutableClock;
import dev.tkkr.moonbase.link.BackendCompatibility;
import dev.tkkr.moonbase.velocity.link.CrossServerCheck.Outcome;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CrossServerCheckTest {
    private static final int CLIENT = 800;
    private final AtomicReference<CrossServerRules> rules = new AtomicReference<>(CrossServerRules.DEFAULTS);
    private final Map<String, BackendCompatibility> reports = new HashMap<>(Map.of(
            "lobby", new BackendCompatibility("paper", "26.1", Map.of()),
            "survival", new BackendCompatibility("fabric", "26.1", Map.of()),
            "modded", new BackendCompatibility("neoforge", "26.1", Map.of("create", "6.0.1"))));
    private final Map<String, Integer> protocols = new HashMap<>(Map.of("lobby", CLIENT, "survival", CLIENT,
            "modded", CLIENT));
    private final AtomicInteger pings = new AtomicInteger();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-11T00:00:00Z"));
    private final CrossServerCheck check = new CrossServerCheck(rules::get, name -> reports.get(name.toLowerCase()), (server, protocol) -> {
        pings.incrementAndGet();
        Integer reported = protocols.get(server.toLowerCase());
        return reported == null ? CompletableFuture.failedFuture(new java.io.IOException("offline"))
                : CompletableFuture.completedFuture(reported);
    }, clock);

    private Outcome outcome(String origin, String destination, boolean bypass) {
        return check.check(CLIENT, origin, destination, bypass).join().outcome();
    }

    @Test
    void rulesLimitWhereServersSendAndReceivePlayers() {
        rules.set(CrossServerRules.of(true, List.of("Lobby"), List.of("modded"),
                Map.of("main", List.of("lobby", "survival")), true));
        assertEquals(Outcome.OUTGOING, outcome("lobby", "survival", false));
        assertEquals(Outcome.ALLOWED, outcome("survival", "LOBBY", false));
        assertEquals(Outcome.INCOMING, outcome("survival", "modded", false));
        assertEquals(Outcome.ALLOWED, outcome("lobby", "lobby", false));

        rules.set(CrossServerRules.of(true, List.of(), List.of(), Map.of("main", List.of("lobby")), true));
        assertEquals(Outcome.GROUP, outcome("lobby", "survival", false));
        assertEquals(Outcome.ALLOWED, outcome("lobby", "survival", true), "staff skip the rules");

        rules.set(CrossServerRules.of(false, List.of(), List.of(), Map.of(), true));
        assertEquals(Outcome.DISABLED, outcome("survival", "lobby", false));
        assertThrows(IllegalArgumentException.class, () -> CrossServerRules.of(true, List.of(), List.of(),
                Map.of("a", List.of("lobby"), "b", List.of("Lobby")), true));
        assertNull(CrossServerRules.DEFAULTS.check("a", "b"));
    }

    @Test
    void clientsCanOnlyReachServersWhoseContentTheirServerAlsoHad() {
        assertEquals(Outcome.CONTENT, outcome("lobby", "modded", false));
        assertEquals(Map.of("create", "6.0.1"), check.check(CLIENT, "lobby", "modded", true).join().missing());
        assertEquals(Outcome.ALLOWED, outcome("modded", "lobby", false));

        reports.put("modded-two", new BackendCompatibility("neoforge", "26.1", Map.of("create", "6.1.0")));
        protocols.put("modded-two", CLIENT);
        assertEquals(Outcome.CONTENT, outcome("modded", "modded-two", true), "nobody skips compatibility");

        assertEquals(Outcome.UNKNOWN, outcome("lobby", "unlinked", false));
        rules.set(CrossServerRules.of(true, List.of(), List.of(), Map.of(), false));
        assertEquals(Outcome.ALLOWED, outcome("lobby", "modded", false));
    }

    @Test
    void pendingPingsAreSharedByDestinationAndProtocolAndRetriedAfterFailure() {
        var pending = new CompletableFuture<Integer>();
        var checker = new CrossServerCheck(rules::get, reports::get, (server, protocol) ->
                pings.incrementAndGet() == 1 ? pending : CompletableFuture.completedFuture(protocol), clock);
        var first = checker.check(CLIENT, "lobby", "survival", false);
        var second = checker.check(CLIENT, "modded", "survival", false);
        assertEquals(1, pings.get());
        assertEquals(Outcome.ALLOWED, checker.check(CLIENT + 1, "lobby", "survival", false).join().outcome());
        pending.completeExceptionally(new IllegalStateException("offline"));
        for (var result : List.of(first, second)) assertEquals(Outcome.UNAVAILABLE, result.join().outcome());
        assertEquals(Outcome.ALLOWED, checker.check(CLIENT, "lobby", "survival", false).join().outcome());
        assertEquals(3, pings.get());
    }

    @Test
    void theDestinationMustAcceptTheClientsGameVersion() {
        protocols.put("survival", CLIENT + 1);
        assertEquals(Outcome.VERSION, outcome("lobby", "survival", false));
        protocols.remove("survival");
        clock.advance(CrossServerCheck.PING_CACHE);
        assertEquals(Outcome.UNAVAILABLE, outcome("lobby", "survival", false));
        protocols.put("survival", CLIENT);
        assertEquals(Outcome.ALLOWED, outcome("lobby", "survival", false), "failed pings are not kept");

        int before = pings.get();
        assertEquals(Outcome.ALLOWED, outcome("modded", "survival", false));
        assertEquals(before, pings.get(), "a recent answer is reused");
        clock.advance(CrossServerCheck.PING_CACHE);
        outcome("modded", "survival", false);
        assertEquals(before + 1, pings.get());
    }
}
