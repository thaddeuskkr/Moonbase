package dev.tkkr.moonbase.utility;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

public final class ActivityCommands {
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
            .withZone(ZoneOffset.UTC);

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
                readOthers, messages, activity.now());
    }

    /** Sends the usage message and returns false when {@code args} do not fit {@code command}. */
    public static boolean validate(String command, String[] args, Messages messages) {
        boolean summary = command.equals("seen") || command.equals("whois");
        if ((summary && args.length != 1) || args.length > 2) {
            messages.send("activity-usage", "<red>Usage: " + ClickArguments.suggest("/seen ", "/seen <player>") + " or "
                    + ClickArguments.suggest("/playtime ", "/playtime [player] [server]") + "</red>");
            return false;
        }
        return true;
    }

    /**
     * Answers {@code command} with {@code view}, the record for {@code self} when {@code args} is empty and for the
     * player named by {@code args[0]} otherwise. {@code args} must already have passed {@link #validate}.
     */
    public static void respond(PlayerActivity.View view, UUID self, String command, String[] args,
                               Predicate<UUID> visible, boolean readOthers, Messages messages, Instant now) {
        boolean summary = command.equals("seen") || command.equals("whois");
        if (command.equals("playtime") && args.length > 0 && !readOthers
                && (view == null || !view.id().equals(self))) {
            messages.send("no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        if (view != null && (view.online() || view.hidden()) && !visible.test(view.id())) {
            view = view.lastVisible();
        }
        if (view == null) {
            messages.send("activity-unknown", "<red>No activity has been recorded for that player yet.</red>");
            return;
        }
        if (summary) {
            var values = Map.of("player", view.name(), "server", view.server(),
                    "date", view.lastSeen().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString(),
                    "relative", relative(Duration.between(view.lastSeen(), now)),
                    "time", UTC.format(view.lastSeen()),
                    "duration", format(view.totalMillis()));
            if (command.equals("whois")) {
                messages.send(view.online() ? "whois-online" : "whois-offline",
                        view.online() ? "<gray><player> is online on <server> · Total playtime <duration>.</gray>"
                                : "<gray><player> was last seen on <server> <relative> (<time> UTC) · Total playtime <duration>.</gray>",
                        values);
            } else {
                messages.send(view.online() ? "seen-online" : "seen-offline",
                        view.online() ? "<gray>Player <player> is online on <server>.</gray>"
                                : "<gray>Player <player> was last seen on <server> <relative> (<time> UTC).</gray>", values);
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
        String name = view.name();
        view.serverMillis().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> serverTime(name, entry, messages));
    }

    private static void serverTime(String name, Map.Entry<String, Long> server, Messages messages) {
        messages.send("playtime-server", "<gray><server>: <duration>.</gray>",
                Map.of("player", name, "server", server.getKey(), "duration", format(server.getValue())));
    }

    /** A {@code /playtimetop} request: a server, or null for total playtime, and a page counting from 1. */
    public record TopQuery(String server, int page) {
        /** The index of the first entry on this page. */
        public int offset(int pageSize) {
            return (int) Math.min(Integer.MAX_VALUE, (long) (page - 1) * pageSize);
        }
    }

    /**
     * Reads {@code /playtimetop [server] [page]}: a lone number is a page. Sends the usage message and returns null
     * when the arguments do not fit.
     */
    public static TopQuery top(String[] args, Messages messages) {
        String server = null;
        String page = null;
        if (args.length == 1) {
            if (args[0].chars().allMatch(Character::isDigit)) {
                page = args[0];
            } else {
                server = args[0];
            }
        } else if (args.length == 2) {
            server = args[0];
            page = args[1];
        } else if (args.length > 2) {
            server = "";
        }
        int number;
        try {
            number = page == null ? 1 : Integer.parseInt(page);
        } catch (NumberFormatException tooLarge) {
            number = 0;
        }
        if (number < 1 || (server != null && (server.isEmpty() || server.length() > 128))) {
            messages.send("playtime-top-usage", "<red>Usage: "
                    + ClickArguments.suggest("/playtimetop ", "/playtimetop [server] [page]") + "</red>");
            return null;
        }
        return new TopQuery(server, number);
    }

    /** Sends a page of the playtime leaderboard for {@code query}. */
    public static void respondTop(PlayerActivity.Ranking ranking, TopQuery query, int pageSize, Messages messages) {
        if (ranking.total() == 0) {
            if (query.server() == null) {
                messages.send("playtime-top-empty", "<red>No playtime has been recorded yet.</red>");
            } else {
                messages.send("playtime-unknown-server", "<red>No playtime has been recorded on <server> yet.</red>",
                        Map.of("server", query.server()));
            }
            return;
        }
        int pages = (ranking.total() + pageSize - 1) / pageSize;
        if (query.page() > pages) {
            messages.send("playtime-top-page-missing", "<red>There is no page <page>. The leaderboard has <pages> page(s).</red>",
                    Map.of("page", Integer.toString(query.page()), "pages", Integer.toString(pages)));
            return;
        }
        Map<String, String> header = Map.of("page", Integer.toString(query.page()), "pages", Integer.toString(pages),
                "count", Integer.toString(ranking.total()),
                "server", ranking.server() == null ? "" : ranking.server());
        if (ranking.server() == null) {
            messages.send("playtime-top-header", "<gold>Top playtime</gold> <gray>· page <page> of <pages></gray>", header);
        } else {
            messages.send("playtime-top-header-server",
                    "<gold>Top playtime on <server></gold> <gray>· page <page> of <pages></gray>", header);
        }
        PlayerActivity.Ranked self = ranking.self();
        for (PlayerActivity.Ranked entry : ranking.entries()) {
            if (self != null && entry.id().equals(self.id())) {
                messages.send("playtime-top-entry-self",
                        "<gray><rank>.</gray> <green><player></green> <gray>· <duration></gray>", ranked(entry));
            } else {
                messages.send("playtime-top-entry",
                        "<gray><rank>.</gray> <white><player></white> <gray>· <duration></gray>", ranked(entry));
            }
        }
        if (self != null && ranking.entries().stream().noneMatch(entry -> entry.id().equals(self.id()))) {
            messages.send("playtime-top-self", "<gray>Your rank: <rank> of <count> with <duration>.</gray>",
                    with(ranked(self), "count", Integer.toString(ranking.total())));
        }
        if (query.page() < pages) {
            String next = "/playtimetop " + (ranking.server() == null ? "" : ranking.server() + " ") + (query.page() + 1);
            messages.send("playtime-top-next", "<gray>Use " + ClickArguments.run("<command>", "green")
                    + " for the next page.</gray>", Map.of("command", next));
        }
    }

    private static Map<String, String> ranked(PlayerActivity.Ranked entry) {
        return Map.of("rank", Integer.toString(entry.rank()), "player", entry.name(), "duration", format(entry.millis()));
    }

    private static Map<String, String> with(Map<String, String> values, String key, String value) {
        var merged = new java.util.HashMap<>(values);
        merged.put(key, value);
        return Map.copyOf(merged);
    }

    static String relative(Duration elapsed) {
        if (elapsed.toDays() > 0) {
            return ago(elapsed.toDays(), "day");
        }
        if (elapsed.toHours() > 0) {
            return ago(elapsed.toHours(), "hour");
        }
        if (elapsed.toMinutes() > 0) {
            return ago(elapsed.toMinutes(), "minute");
        }
        return elapsed.toSeconds() < 5 ? "just now" : ago(elapsed.toSeconds(), "second");
    }

    private static String ago(long count, String unit) {
        return count + " " + unit + (count == 1 ? "" : "s") + " ago";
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
