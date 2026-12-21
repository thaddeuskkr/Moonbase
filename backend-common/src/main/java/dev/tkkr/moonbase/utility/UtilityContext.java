package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.link.BackendSettings;
import dev.tkkr.moonbase.utility.UtilityCommands.Platform;
import dev.tkkr.moonbase.utility.UtilityCommands.Position;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;

import static dev.tkkr.moonbase.utility.UtilityCommands.canonical;
import static dev.tkkr.moonbase.utility.UtilityCommands.toggleFallback;

/** Shared platform access, permission checks, target selection and command responses. */
abstract class UtilityContext<P> {
    final Platform<P> platform;
    final Supplier<BackendSettings> settings;
    final boolean networked;
    final Clock clock;
    final DialogActions dialogs;

    UtilityContext(Platform<P> platform, Supplier<BackendSettings> settings, boolean networked, Clock clock) {
        this(platform, settings, networked, clock, new DialogActions(clock));
    }

    private UtilityContext(Platform<P> platform, Supplier<BackendSettings> settings, boolean networked,
                           Clock clock, DialogActions dialogs) {
        this.dialogs = dialogs;
        this.platform = platform;
        this.settings = settings;
        this.networked = networked;
        this.clock = clock;
    }

    UtilityContext(UtilityContext<P> context) {
        this(context.platform, context.settings, context.networked, context.clock, context.dialogs);
    }

    /** A configurable response: its {@code backend} message key, standalone fallback, and placeholders. */
    record Feedback(String key, String fallback, Map<String, String> values) {
        Feedback(String key, String fallback) {
            this(key, fallback, Map.of());
        }
    }

    static final Feedback BED_MISSING = new Feedback("bed-missing",
            "<red>Your bed is either unset, missing or blocked.</red>");
    static final Feedback TELEPORTED_BED = new Feedback("teleported-bed",
            "<green>Teleported you to your bed at <coords> in <world>.</green>");
    static final Feedback SPAWN_MISSING = new Feedback("spawn-missing",
            "<red>This server's spawn could not be found.</red>");
    static final Feedback TELEPORTED_SPAWN = new Feedback("teleported-spawn",
            "<green>Teleported you to spawn at <coords> in <world>.</green>");
    static final Feedback LANDING_UNSAFE = new Feedback("landing-unsafe",
            "<red>That destination is not safe, and there is no safe place to land near it.</red>");
    static final Feedback LANDING_ADJUSTED = new Feedback("landing-adjusted",
            "<yellow>Your destination was not safe, so you landed at the nearest safe spot instead.</yellow>");

    static Map<String, String> with(Map<String, String> first, Map<String, String> second) {
        var merged = new HashMap<>(first);
        merged.putAll(second);
        return Map.copyOf(merged);
    }

    boolean same(P first, P second) {
        return platform.id(first).equals(platform.id(second));
    }

    static Map<String, String> coordinates(Position position) {
        return Map.of("world", position.world(),
                "x", String.format(Locale.ROOT, "%.2f", position.x()),
                "y", String.format(Locale.ROOT, "%.2f", position.y()),
                "z", String.format(Locale.ROOT, "%.2f", position.z()),
                "yaw", String.format(Locale.ROOT, "%.1f", position.yaw()),
                "pitch", String.format(Locale.ROOT, "%.1f", position.pitch()));
    }

    boolean accessible(P player, String command) {
        return settings.get().utilitiesEnabled() && allowed(player, command) && !utilities().disabled(command)
                && !settings.get().commands().blocks(command, List.of("moonbase"), node -> platform.allowed(player, node));
    }

    boolean offers(P player, String command) {
        var restrictions = settings.get().commands();
        java.util.function.Predicate<String> permitted = permission -> platform.allowed(player, permission);
        return allowed(player, command) && !utilities().disabled(command)
                && !restrictions.hides(command, List.of("moonbase"), permitted);
    }

    boolean showDialog(P player, String page) {
        return platform.dialog(player, dialogs.bind(platform.id(player), page));
    }

    void confirm(P player, TravelDialogs.Confirmation confirmation, boolean textMode) {
        if (textMode || !utilities().menu().enabled() || !showDialog(player, confirmation.page())) {
            respond(player, "travel-confirm", TravelDialogs.CONFIRM, confirmation.values());
        }
    }

    void toggled(P player, String name, boolean enabled) {
        String key = name + (enabled ? "-enabled" : "-disabled");
        respond(player, key, toggleFallback(key), Map.of("player", platform.name(player)));
    }

    /**
     * Finds a player {@code viewer} can see: an exact name, {@code @s} or {@code @p} for the viewer,
     * or a name prefix that matches exactly one visible player.
     */
    P target(P viewer, String name) {
        List<P> matches = matches(viewer, name);
        if (matches.size() == 1) {
            return matches.getFirst();
        }
        if (matches.isEmpty()) {
            respond(viewer, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
        } else {
            respond(viewer, "target-ambiguous", "<red>More than one player matches <name>. Type more of their name.</red>",
                    Map.of("name", name));
        }
        return null;
    }

    /** Returns the exact or {@code @s}/{@code @p} match, else up to two visible players whose names start with {@code name}. */
    List<P> matches(P viewer, String name) {
        if (name.equalsIgnoreCase("@s") || name.equalsIgnoreCase("@p")) {
            return List.of(viewer);
        }
        P exact = platform.find(name);
        if (exact != null && platform.canSee(viewer, exact)) {
            return List.of(exact);
        }
        String prefix = name.toLowerCase(Locale.ROOT);
        return prefix.isEmpty() ? List.of() : platform.players().stream()
                .filter(other -> platform.canSee(viewer, other)
                        && platform.name(other).toLowerCase(Locale.ROOT).startsWith(prefix)).limit(2).toList();
    }

    /**
     * What one command did to its targets. With one target the sender hears about it at once, as before. With several,
     * the sender gets one message per outcome instead, naming the player when only one shares it and counting the
     * players otherwise; each target other than the sender still gets its own message.
     */
    final class Outcomes {
        final P sender;
        final boolean several;
        final Map<String, Outcome> collected = new LinkedHashMap<>();

        record Outcome(String key, String fallback, Map<String, String> values, List<String> players) {
        }

        Outcomes(P sender, int targets) {
            this.sender = sender;
            this.several = targets > 1;
        }

        boolean several() {
            return several;
        }

        /** Whether {@code subject} gets its own message; a sender among several targets gets the summary instead. */
        boolean tells(P subject) {
            return !(several && same(sender, subject));
        }

        /** Tells the sender what happened to {@code subject}. With one target, only when it is someone else. */
        void report(P subject, String key, String fallback, Map<String, String> values) {
            if (several) {
                collect(subject, key, fallback, values);
            } else if (!same(sender, subject)) {
                respond(sender, key, fallback, values);
            }
        }

        /** Tells the sender what happened to {@code subject}, even when it is the sender, such as a failure. */
        void always(P subject, String key, String fallback, Map<String, String> values) {
            if (several) {
                collect(subject, key, fallback, values);
            } else {
                respond(sender, key, fallback, values);
            }
        }

        void collect(P subject, String key, String fallback, Map<String, String> values) {
            Map<String, String> shared = new TreeMap<>(values);
            shared.remove("player");
            collected.computeIfAbsent(key + shared, ignored -> new Outcome(key, fallback, shared, new ArrayList<>()))
                    .players().add(platform.name(subject));
        }

        /** Sends the collected outcomes. A message without a player, such as a usage error, is sent once. */
        void send() {
            for (Outcome outcome : collected.values()) {
                Map<String, String> values = new HashMap<>(outcome.values());
                values.put("player", outcome.players().size() == 1 ? outcome.players().getFirst()
                        : settings.get().messages().getOrDefault("target-count", "<count> players")
                        .replace("<count>", Integer.toString(outcome.players().size())));
                respond(sender, outcome.key(), outcome.fallback(), values);
            }
            collected.clear();
        }
    }

    /**
     * Resolves a command target. {@code *} selects every online player you can see and requires
     * {@code moonbase.command.<command>.all}; targeting someone else needs {@code .others} when {@code othersGated}.
     * Returns null after telling the sender why nobody matched.
     */
    List<P> targets(P sender, String command, String token, boolean othersGated) {
        if (UtilityCommands.allPlayers(token)) {
            if (!platform.allowed(sender, "moonbase.command." + command + ".all")) {
                respond(sender, "no-permission", "<red>You do not have permission to do that.</red>");
                return null;
            }
            List<P> everyone = platform.players().stream().filter(other -> platform.canSee(sender, other)).toList();
            if (everyone.isEmpty()) {
                respond(sender, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
                return null;
            }
            return everyone;
        }
        P found = target(sender, token);
        if (found == null) {
            return null;
        }
        if (othersGated && !same(sender, found) && !platform.allowed(sender, "moonbase.command." + command + ".others")) {
            respond(sender, "no-permission", "<red>You do not have permission to do that.</red>");
            return null;
        }
        return List.of(found);
    }

    public boolean allowed(P player, String command) {
        return platform.allowed(player, "moonbase.command." + canonical(command));
    }

    UtilitySettings utilities() {
        return settings.get().utilities();
    }

    void respond(P player, String key, String fallback) {
        respond(player, key, fallback, Map.of());
    }

    void respond(P player, String key, String fallback, Map<String, String> values) {
        BackendSettings settings = this.settings.get();
        platform.message(player, settings.prefix(), settings.messages().getOrDefault(key, fallback), values);
    }
}
