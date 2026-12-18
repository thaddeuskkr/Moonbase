package dev.tkkr.moonbase.utility;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static dev.tkkr.moonbase.utility.DialogIcon.head;
import static dev.tkkr.moonbase.utility.DialogIcon.item;

public final class ActivityCommands {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", java.util.Locale.ROOT);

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
                               Predicate<UUID> visible, boolean readOthers, ZoneId timezone, Messages messages) {
        if (!validate(command, args, messages)) {
            return;
        }
        respond(args.length == 0 ? activity.find(self) : activity.find(args[0]), self, command, args, visible,
                readOthers, timezone, messages, activity.now());
    }

    /** Sends the usage message and returns false when {@code args} do not fit {@code command}. */
    public static boolean validate(String command, String[] args, Messages messages) {
        boolean summary = command.equals("seen") || command.equals("whois");
        if (command.equals("profile") && args.length > 1) {
            messages.send("profile-usage", "<red>Usage: /profile [player]</red>");
            return false;
        }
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
                               Predicate<UUID> visible, boolean readOthers, ZoneId timezone, Messages messages, Instant now) {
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
            var values = activityValues(view, now, timezone);
            if (command.equals("whois")) {
                messages.send(view.online() ? "whois-online" : "whois-offline",
                        view.online() ? "<gray><player> is online on <server> · Total playtime <duration>.</gray>"
                                : "<gray><player> was last seen on <server> <relative> (<time> <timezone>) · Total playtime <duration>.</gray>",
                        values);
            } else {
                messages.send(view.online() ? "seen-online" : "seen-offline",
                        view.online() ? "<gray>Player <player> is online on <server>.</gray>"
                                : "<gray>Player <player> was last seen on <server> <relative> (<time> <timezone>).</gray>", values);
            }
            return;
        }
        var servers = view.serverTotals();
        if (args.length == 2) {
            var match = servers.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(args[1]))
                    .findFirst().orElse(null);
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
        messages.send("playtime-periods", "<gray>Today <today> · Week <week> · Month <month></gray>",
                Map.of("today", format(PlaytimePeriod.TODAY.millis(view.days(), now)),
                        "week", format(PlaytimePeriod.WEEK.millis(view.days(), now)),
                        "month", format(PlaytimePeriod.MONTH.millis(view.days(), now))));
        messages.send("playtime-boards", ClickArguments.run("/playtimetop -today", "[Today]", "green")
                + " " + ClickArguments.run("/playtimetop -week", "[Week]", "green")
                + " " + ClickArguments.run("/playtimetop -month", "[Month]", "green")
                + " " + ClickArguments.run("/playtimetop", "[All time]", "green"));
        String name = view.name();
        servers.entrySet().forEach(entry -> serverTime(name, entry, messages));
    }

    private static Map<String, String> activityValues(PlayerActivity.View view, Instant now, ZoneId timezone) {
        var seen = view.lastSeen().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).atZone(timezone);
        return Map.of("player", view.name(), "server", view.server(),
                "date", DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(seen),
                "time", TIME.format(seen), "timezone", timezone.getId(),
                "relative", relative(Duration.between(view.lastSeen(), now)), "duration", format(view.totalMillis()));
    }

    /** Offline cards must never use a hidden player's real logout or the time of a live heartbeat. */
    public static String lastSeen(PlayerActivity.View view, Instant now, ZoneId timezone) {
        if (view != null && view.hidden()) view = view.lastVisible();
        if (view == null || view.online()) return "Last online unknown";
        var values = activityValues(view, now, timezone);
        return "Last online " + values.get("relative") + " · " + values.get("time") + " " + values.get("timezone");
    }

    public static String profileDialog(String title, PlayerActivity.View view, UUID self, UUID friend, Predicate<UUID> visible,
                                       Predicate<String> available, ZoneId timezone, Predicate<UUID> away,
                                       java.util.function.Function<UUID, PlayerStats> stats) {
        var page = new DialogPage(title, 2, friend == null ? SettingsDialogs.ROOT : FriendDialogs.view(friend));
        profile(view, self, visible, available, timezone, (key, fallback, values) -> {
            switch (key) {
                case "profile-online", "profile-away" -> page.line(head(view.id()), values.get("player")
                        + (key.equals("profile-away") ? "  ·  AFK" : "  ·  Online") + "  ·  " + values.get("server"));
                case "profile-offline" -> {
                    page.line(head(view.id()), values.get("player") + "  ·  Offline  ·  " + values.get("server"));
                    if (available.test("seen")) page.line("Last online " + values.get("relative"));
                }
                case "activity-unknown" -> page.line("No recorded activity for that player.");
                case "profile-time" -> page.line("Playtime  ·  " + values.get("duration"));
                case "profile-combat" -> page.line("Kills " + values.get("kills") + "  ·  Mobs " + values.get("mobs")
                        + "  ·  Deaths " + values.get("deaths"));
                case "profile-travel" -> page.line("On foot " + values.get("metres") + " m  ·  Jumps " + values.get("jumps"));
            }
        }, Instant.now(), away, stats);
        if (friend != null) return page.json();
        return page.text("Player Name", 32).action(item("spyglass"), "Look Up Player", "Show stats for the name above.", DialogPage.UI + "stats $(name)")
                .action(head(self), "My Stats", "Go back to your own stats.", DialogPage.UI + "stats").json();
    }

    public static void profile(PlayerActivity.View view, UUID self, Predicate<UUID> visible,
                               Predicate<String> available, ZoneId timezone, Messages messages, Instant now) {
        profile(view, self, visible, available, timezone, messages, now, ignored -> false, ignored -> null);
    }

    public static void profile(PlayerActivity.View view, UUID self, Predicate<UUID> visible,
                               Predicate<String> available, ZoneId timezone, Messages messages, Instant now,
                               Predicate<UUID> away, java.util.function.Function<UUID, PlayerStats> stats) {
        if (view != null && (view.hidden() || view.online()) && !visible.test(view.id())) {
            view = view.lastVisible();
        }
        if (view == null) {
            messages.send("activity-unknown", "<red>No activity has been recorded for that player yet.</red>");
            return;
        }
        var values = activityValues(view, now, timezone);
        if (view.online()) {
            if (away.test(view.id())) {
                messages.send("profile-away", "<gold><player></gold> <yellow>● AFK</yellow> <gray>· <server></gray>", values);
            } else {
                messages.send("profile-online", "<gold><player></gold> <green>● Online</green> <gray>· <server></gray>", values);
            }
        } else {
            messages.send("profile-offline", "<gold><player></gold> <gray>· Last seen <relative> on <server></gray>", values);
        }
        boolean own = self.equals(view.id());
        if (available.test("playtime") && (own || available.test("playtime.others"))) {
            messages.send("profile-time", ClickArguments.run("/playtime <player>", "[Playtime]", "green")
                    + " <gray><duration></gray>", values);
        }
        PlayerStats counters = view.online() ? stats.apply(view.id()) : view.stats();
        if (counters != null) {
            messages.send("profile-combat", "<gray>Players killed <white><kills></white> · Mobs <white><mobs></white> · Deaths <white><deaths></white></gray>",
                    Map.of("kills", Integer.toString(counters.kills()), "mobs", Integer.toString(counters.mobs()),
                            "deaths", Integer.toString(counters.deaths())));
            messages.send("profile-travel", "<gray>On foot <white><metres> m</white> · Jumps <white><jumps></white></gray>",
                    Map.of("metres", Long.toString(counters.metres()), "jumps", Integer.toString(counters.jumps())));
        }
        if (own && view.online() && available.test("afk")) {
            if (away.test(view.id())) {
                messages.send("profile-return", ClickArguments.run("/afk off", "[Return]", "green"));
            } else {
                messages.send("profile-afk", ClickArguments.run("/afk on", "[Go AFK]", "yellow"));
            }
        }
        if (!own && view.name().matches("[a-zA-Z0-9_.-]+")) {
            if (view.online() && available.test("message")) {
                messages.send("profile-message", ClickArguments.suggest("/msg <player> ", "[Message]", "yellow"), values);
            }
            if (view.online() && available.test("tpa")) {
                messages.send("profile-request", ClickArguments.suggest("/tpa <player>", "[Request teleport]", "yellow"), values);
            }
            if (available.test("mail")) {
                messages.send("profile-mail", ClickArguments.suggest("/mail send <player> ", "[Mail]", "yellow"), values);
            }
            if (view.online() && available.test("ignore")) {
                messages.send("profile-ignore", ClickArguments.suggest("/ignore <player>", "[Toggle ignore]", "yellow"), values);
            }
        }
        messages.send("profile-back", ClickArguments.run("/moonbase", "[Main menu]", "green"));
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
        var period = PlaytimePeriod.of(query.server());
        if (ranking.total() == 0) {
            if (query.server() == null || period != null) {
                messages.send("playtime-top-empty", "<red>No playtime has been recorded yet.</red>");
            } else {
                messages.send("playtime-unknown-server", "<red>No playtime has been recorded on <server> yet.</red>",
                        Map.of("server", query.server()));
            }
            return;
        }
        int pages = Math.ceilDiv(ranking.total(), pageSize);
        if (query.page() > pages) {
            messages.send("playtime-top-page-missing", "<red>There is no page <page>. The leaderboard has <pages> page(s).</red>",
                    Map.of("page", Integer.toString(query.page()), "pages", Integer.toString(pages)));
            return;
        }
        Map<String, String> header = Map.of("page", Integer.toString(query.page()), "pages", Integer.toString(pages),
                "count", Integer.toString(ranking.total()),
                "server", ranking.server() == null ? "" : ranking.server());
        if (period != null) {
            messages.send("playtime-period-header", "<gold>Top playtime · <period></gold> <gray>· page <page> of <pages></gray>",
                    with(header, "period", period.label));
        } else if (ranking.server() == null) {
            messages.send("playtime-top-header", "<gold>Top playtime</gold> <gray>· page <page> of <pages></gray>", header);
        } else {
            messages.send("playtime-top-header-server",
                    "<gold>Top playtime on <server></gold> <gray>· page <page> of <pages></gray>", header);
        }
        PlayerActivity.Ranked self = ranking.self();
        for (PlayerActivity.Ranked entry : ranking.entries()) {
            if (self != null && entry.id().equals(self.id())) {
                messages.send("playtime-top-entry-self",
                        "<gray><rank>.</gray> <click:run_command:\"/profile <player>\"><green><player></green></click> <gray>· <duration></gray>", ranked(entry));
            } else {
                messages.send("playtime-top-entry",
                        "<gray><rank>.</gray> <click:run_command:\"/profile <player>\"><white><player></white></click> <gray>· <duration></gray>", ranked(entry));
            }
        }
        if (self != null && ranking.entries().stream().noneMatch(entry -> entry.id().equals(self.id()))) {
            messages.send("playtime-top-self", "<gray>Your rank: <rank> of <count> with <duration>.</gray>",
                    with(ranked(self), "count", Integer.toString(ranking.total())));
        }
        String command = "/playtimetop " + (ranking.server() == null ? "" : ranking.server() + " ");
        if (query.page() > 1) {
            messages.send("playtime-top-previous", ClickArguments.run("<command>", "[Previous]", "green"),
                    Map.of("command", command + (query.page() - 1)));
        }
        if (query.page() < pages) {
            String next = command + (query.page() + 1);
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

    public static String format(long millis) {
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
