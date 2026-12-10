package dev.tkkr.moonbase.velocity.delivery;

import com.velocitypowered.api.network.ProtocolState;
import com.velocitypowered.api.proxy.Player;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class GlobalChatBuffer {
    private static final int MAX_QUEUED = 32;
    private static final Duration MAX_ENTER_WAIT = Duration.ofSeconds(5);

    private record Pending(Instant expires, Runnable delivery) {
    }

    private static final class Transition {
        private final Instant started;
        private final ArrayDeque<Pending> messages = new ArrayDeque<>();
        private boolean entered;

        Transition(Instant started) {
            this.started = started;
        }
    }

    private final Clock clock;
    private final Map<Player, Transition> transitions = new ConcurrentHashMap<>();

    GlobalChatBuffer(Clock clock) {
        this.clock = clock;
    }

    void begin(Player player) {
        transitions.computeIfAbsent(player, ignored -> new Transition(clock.instant()));
    }

    void entered(Player player) {
        transitions.compute(player, (session, transition) -> {
            Transition current = transition == null ? new Transition(clock.instant()) : transition;
            current.entered = true;
            return current;
        });
    }

    void deliver(Player player, Instant expires, Runnable delivery) {
        transitions.compute(player, (session, transition) -> {
            boolean configuring = player.getProtocolState() == ProtocolState.CONFIGURATION;
            if (transition == null && !configuring) {
                delivery.run();
                return null;
            }
            Instant now = clock.instant();
            Transition current = transition == null ? new Transition(now) : transition;
            current.entered |= configuring;
            current.messages.removeIf(message -> !message.expires().isAfter(now));
            if (current.messages.size() >= MAX_QUEUED) {
                current.messages.removeFirst();
            }
            current.messages.addLast(new Pending(expires, delivery));
            return current;
        });
    }

    void flushReady() {
        transitions.keySet().forEach(this::finish);
    }

    void finish(Player player) {
        transitions.computeIfPresent(player, (session, transition) -> {
            if (!player.isActive()) {
                return null;
            }
            Instant now = clock.instant();
            if (player.getProtocolState() == ProtocolState.CONFIGURATION) {
                transition.entered = true;
                transition.messages.removeIf(message -> !message.expires().isAfter(now));
                return transition;
            }
            if (!transition.entered && now.isBefore(transition.started.plus(MAX_ENTER_WAIT))) {
                return transition;
            }
            if (player.getProtocolState() == ProtocolState.PLAY) {
                for (Pending message : transition.messages) {
                    if (message.expires().isAfter(now)) {
                        message.delivery().run();
                    }
                }
            }
            return null;
        });
    }

    void disconnect(Player player) {
        transitions.remove(player);
    }
}
