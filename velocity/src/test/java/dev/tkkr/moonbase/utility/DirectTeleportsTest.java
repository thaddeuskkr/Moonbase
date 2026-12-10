package dev.tkkr.moonbase.utility;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DirectTeleportsTest {
    private final List<String> moves = new ArrayList<>();
    private final List<DirectTeleports.Rejection> rejected = new ArrayList<>();

    @Test
    void normalTeleportsRespectOptOutAndOverridesCanBypassIt() {
        execute("tp", new String[]{"Bob"}, false, Set.of("Bob"));
        execute("tphere", new String[]{"Bob"}, false, Set.of("Bob"));
        execute("tpo", new String[]{"Bob"}, false, Set.of("Bob"));
        execute("tpohere", new String[]{"Bob"}, false, Set.of("Bob"));
        assertEquals(List.of(DirectTeleports.Rejection.UNAVAILABLE, DirectTeleports.Rejection.UNAVAILABLE), rejected);
        assertEquals(List.of("Alice → Bob", "Bob → Alice"), moves);
    }

    @Test
    void requiresSeparatePermissionToMoveOnePlayerToAnotherAndFiltersHiddenPlayers() {
        execute("tp", new String[]{"Bob", "Alice"}, false, Set.of());
        execute("tp", new String[]{"Bob", "Alice"}, true, Set.of());
        execute("tpall", new String[0], true, Set.of());
        assertEquals(List.of(DirectTeleports.Rejection.NO_PERMISSION), rejected);
        assertEquals(List.of("Bob → Alice", "Bob → Alice"), moves);
    }

    private void execute(String command, String[] args, boolean others, Set<String> optedOut) {
        DirectTeleports.execute("Alice", command, args, List.of("Alice", "Bob", "Hidden"),
                name -> name.equals("Hidden") ? null : name, (viewer, target) -> !target.equals("Hidden"),
                optedOut::contains, others, (from, to) -> moves.add(from + " → " + to), rejected::add);
    }
}
