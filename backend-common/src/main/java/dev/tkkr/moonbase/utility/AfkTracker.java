package dev.tkkr.moonbase.utility;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Chat and commands return a player immediately. Movement is reported with the next sample. */
public final class AfkTracker {
    private sealed interface State {}
    private record Active(long input) implements State {}
    private enum Away implements State { STILL, MOVED }

    private final ConcurrentHashMap<UUID, State> sessions = new ConcurrentHashMap<>();
    private final Clock clock;

    public AfkTracker(Clock clock) {
        this.clock = clock;
    }

    public boolean away(UUID id) {
        return sessions.get(id) instanceof Away;
    }

    public boolean forget(UUID id) {
        return sessions.remove(id) instanceof Away;
    }

    /** Mirror Velocity's decision without running a second idle timer or repeating its feedback. */
    boolean linked(UUID id, boolean away) {
        if (!away) return forget(id);
        return sessions.putIfAbsent(id, Away.STILL) == null;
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
            boolean wasAway = previous instanceof Away;
            boolean away = requested != null ? requested : !wasAway;
            changed[0] = away != wasAway;
            return away ? Away.STILL : new Active(clock.millis());
        });
        feedback(next instanceof Away, messages);
        return changed[0];
    }

    public boolean input(UUID id, ActivityCommands.Messages messages) {
        if (!(sessions.put(id, new Active(clock.millis())) instanceof Away)) return false;
        feedback(false, messages);
        return true;
    }

    public void menuActivity(UUID id) {
        sessions.compute(id, (key, previous) -> previous instanceof Away ? previous : new Active(clock.millis()));
    }

    /** Keep a short tap until the authority clears AFK, including while a linked update is in flight. */
    void movement(UUID id) {
        if (sessions.get(id) == Away.STILL) sessions.replace(id, Away.STILL, Away.MOVED);
    }

    boolean movedWhileAway(UUID id) {
        return sessions.get(id) == Away.MOVED;
    }

    public boolean sample(UUID id, long idleMillis, boolean moved, int timeoutSeconds, ActivityCommands.Messages messages) {
        long now = clock.millis();
        boolean[] changed = {false};
        State next = sessions.compute(id, (key, previous) -> {
            if (previous instanceof Away) {
                if (!moved) return previous;
                changed[0] = true;
                return new Active(now);
            }
            long timeout = timeoutSeconds * 1000L;
            if (timeout <= 0 || idleMillis < timeout) return previous;
            if (previous instanceof Active active && now - active.input < timeout) return previous;
            changed[0] = true;
            return Away.STILL;
        });
        if (changed[0]) feedback(next instanceof Away, messages);
        return changed[0];
    }

    private static void feedback(boolean away, ActivityCommands.Messages messages) {
        if (away) {
            messages.send("afk-on", "<yellow>You are AFK.</yellow> <gray>Move, chat or run a command to return.</gray>");
        } else {
            messages.send("afk-off", "<green>Welcome back! You are no longer AFK.</green>");
        }
    }
}
