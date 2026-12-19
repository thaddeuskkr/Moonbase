package dev.tkkr.moonbase.utility;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Session-local presence. Proxy chat and commands count even when they never reach the game server. */
public final class AfkTracker {
    private record State(long input, boolean away, boolean manual) { }

    private final ConcurrentHashMap<UUID, State> sessions = new ConcurrentHashMap<>();
    private final Clock clock;

    public AfkTracker(Clock clock) {
        this.clock = clock;
    }

    public boolean away(UUID id) {
        State state = sessions.get(id);
        return state != null && state.away;
    }

    public boolean forget(UUID id) {
        State previous = sessions.remove(id);
        return previous != null && previous.away;
    }

    /** Mirror Velocity's decision without running a second idle timer or repeating its feedback. */
    boolean linked(UUID id, boolean away) {
        if (!away) return forget(id);
        return sessions.putIfAbsent(id, new State(0, true, false)) == null;
    }

    public void clear() {
        sessions.clear();
    }

    /** Mutations return true only when sleep eligibility changes. */
    public boolean command(UUID id, String[] args, ActivityCommands.Messages messages) {
        Boolean requested = UtilityCommands.toggleArgument(args);
        if (requested == null && args.length > 0) {
            messages.send("afk-usage", "<red>Usage: /afk [on|off]</red>");
            return false;
        }
        boolean[] changed = {false};
        State next = sessions.compute(id, (key, previous) -> {
            boolean away = requested != null ? requested : previous == null || !previous.away;
            changed[0] = away != (previous != null && previous.away);
            return new State(clock.millis(), away, away);
        });
        feedback(next.away, messages);
        return changed[0];
    }

    public boolean input(UUID id, ActivityCommands.Messages messages) {
        State previous = sessions.put(id, new State(clock.millis(), false, false));
        if (previous != null && previous.away) {
            feedback(false, messages);
            return true;
        }
        return false;
    }

    /** Use elapsed time rather than a remote timestamp. Allow for delivery jitter around a manual /afk. */
    public boolean sample(UUID id, long idleMillis, int timeoutSeconds, ActivityCommands.Messages messages) {
        long now = clock.millis();
        boolean[] changed = {false};
        State next = sessions.compute(id, (key, previous) -> {
            long input = previous == null ? Long.MIN_VALUE : previous.input;
            if (previous != null && previous.manual && now - idleMillis <= input + 250) {
                return previous;
            }
            boolean away = timeoutSeconds > 0 && idleMillis >= timeoutSeconds * 1000L
                    && (input == Long.MIN_VALUE || now - input >= timeoutSeconds * 1000L);
            changed[0] = away != (previous != null && previous.away);
            return new State(input, away, false);
        });
        if (changed[0]) {
            feedback(next.away, messages);
        }
        return changed[0];
    }

    private static void feedback(boolean away, ActivityCommands.Messages messages) {
        if (away) {
            messages.send("afk-on", "<yellow>You are AFK.</yellow> <gray>Move, chat or use /afk off to return.</gray>");
        } else {
            messages.send("afk-off", "<green>Welcome back! You are no longer AFK.</green>");
        }
    }
}
