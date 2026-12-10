package dev.tkkr.moonbase.utility;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

public final class ActivityCommands {
    @FunctionalInterface
    public interface Messages {
        void send(String key, String fallback, Map<String, String> values);

        default void send(String key, String fallback) {
            send(key, fallback, Map.of());
        }
    }

    private ActivityCommands() {
    }

    public static void execute(PlayerActivity activity, UUID self, String command, String[] args,
                               Predicate<UUID> visible, boolean readOthers, Messages messages) {
        if (!validate(command, args, messages)) {
            return;
        }
        respond(args.length == 0 ? activity.find(self) : activity.find(args[0]), self, command, args, visible,
                readOthers, messages);
    }

    /** Sends the usage message and returns false when {@code args} do not fit {@code command}. */
    public static boolean validate(String command, String[] args, Messages messages) {
        boolean summary = command.equals("seen") || command.equals("whois");
        if ((summary && args.length != 1) || args.length > 2) {
            messages.send("activity-usage", "<red>Usage: /seen <player> or /playtime [player] [server]</red>");
            return false;
        }
        return true;
    }

    /**
     * Answers {@code command} with {@code view}, the record for {@code self} when {@code args} is empty and for the
     * player named by {@code args[0]} otherwise. {@code args} must already have passed {@link #validate}.
     */
    public static void respond(PlayerActivity.View view, UUID self, String command, String[] args,
                               Predicate<UUID> visible, boolean readOthers, Messages messages) {
        boolean summary = command.equals("seen") || command.equals("whois");
        if (command.equals("playtime") && args.length > 0 && !readOthers
                && (view == null || !view.id().equals(self))) {
            messages.send("no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        if (view == null || (view.online() && !visible.test(view.id()))) {
            messages.send("activity-unknown", "<red>No activity has been recorded for that player yet.</red>");
            return;
        }
        if (summary) {
            var values = Map.of("player", view.name(), "server", view.server(),
                    "date", view.lastSeen().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString(),
                    "duration", format(view.totalMillis()));
            if (command.equals("whois")) {
                messages.send(view.online() ? "whois-online" : "whois-offline",
                        view.online() ? "<gray><player> is online on <server> · Total playtime <duration>.</gray>"
                                : "<gray><player> was last seen on <server> at <date> (UTC) · Total playtime <duration>.</gray>",
                        values);
            } else {
                messages.send(view.online() ? "seen-online" : "seen-offline",
                        view.online() ? "<gray>Player <player> is online on <server>.</gray>"
                                : "<gray>Player <player> has been offline since <date> (UTC), last seen on <server>.</gray>", values);
            }
            return;
        }
        if (args.length == 2) {
            var match = view.serverMillis().entrySet().stream()
                    .filter(entry -> entry.getKey().equalsIgnoreCase(args[1])).findFirst().orElse(null);
            if (match == null) {
                messages.send("playtime-unknown-server", "<red>No playtime has been recorded on <server> yet.</red>",
                        Map.of("server", args[1]));
            } else {
                serverTime(view.name(), match, messages);
            }
            return;
        }
        messages.send("playtime-total", "<gray>Playtime of <player>: <duration></gray>",
                Map.of("player", view.name(), "duration", format(view.totalMillis())));
        view.serverMillis().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> serverTime(view.name(), entry, messages));
    }

    private static void serverTime(String name, Map.Entry<String, Long> server, Messages messages) {
        messages.send("playtime-server", "<gray><server>: <duration>.</gray>",
                Map.of("player", name, "server", server.getKey(), "duration", format(server.getValue())));
    }

    static String format(long millis) {
        Duration time = Duration.ofMillis(millis);
        if (time.toDays() > 0) {
            return "%dd %dh %dm".formatted(time.toDays(), time.toHoursPart(), time.toMinutesPart());
        }
        if (time.toHours() > 0) {
            return "%dh %dm %ds".formatted(time.toHours(), time.toMinutesPart(), time.toSecondsPart());
        }
        if (time.toMinutes() > 0) {
            return "%dm %ds".formatted(time.toMinutes(), time.toSecondsPart());
        }
        return "%ds".formatted(time.toSeconds());
    }
}
