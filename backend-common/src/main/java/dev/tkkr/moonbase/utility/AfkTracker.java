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

    public void forget(UUID id) {
        sessions.remove(id);
    }

    public void clear() {
        sessions.clear();
    }

    public void command(UUID id, String[] args, ActivityCommands.Messages messages) {
        Boolean requested = UtilityCommands.toggleArgument(args);
        if (requested == null && args.length > 0) {
            messages.send("afk-usage", "<red>Usage: /afk [on|off]</red>");
            return;
        }
        State next = sessions.compute(id, (key, previous) -> {
            boolean away = requested != null ? requested : previous == null || !previous.away;
            return new State(clock.millis(), away, away);
        });
        feedback(next.away, messages);
    }

    public void input(UUID id, ActivityCommands.Messages messages) {
        State previous = sessions.put(id, new State(clock.millis(), false, false));
        if (previous != null && previous.away) {
            feedback(false, messages);
        }
    }

    /** Use elapsed time rather than a remote timestamp. Allow for delivery jitter around a manual /afk. */
    public void sample(UUID id, long idleMillis, int timeoutSeconds, ActivityCommands.Messages messages) {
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
    }

    private static void feedback(boolean away, ActivityCommands.Messages messages) {
        if (away) {
            messages.send("afk-on", "<yellow>You are AFK.</yellow> <gray>Move, chat or use /afk off to return.</gray>");
        } else {
            messages.send("afk-off", "<green>Welcome back! You are no longer AFK.</green>");
        }
    }
}
