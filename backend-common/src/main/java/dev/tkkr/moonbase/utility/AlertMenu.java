package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.link.LinkAuthentication;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

/** Each click describes a whole draft. Only the ordinary alert command can publish it. */
final class AlertMenu {
    private static final String MENU = "/alert menu";
    // Leave room for the longest combination of options and a server picker page, even after a toggle.
    private static final int MAX_SCOPE = CommandAliases.MAX_COMMAND_LENGTH
            - "alert menu countdown  purple chat,discord 1439m59s servers 2147483647".length();
    private static final List<String> PRESETS = List.of("30s", "1m", "3m", "5m", "10m");
    private static final Map<String, String> CHAT_COLOURS = Map.of(
            "pink", "light_purple", "purple", "dark_purple", "blue", "aqua");

    record Entry(String id, String servers, String title) {}

    static void home(Dashboard.Output out, List<Entry> entries, String requested) {
        var page = ChatPage.of(entries, requested);
        out.send("alert-menu-title", "<gold>━━ Alerts · <count> active ━━</gold>",
                Map.of("count", Integer.toString(entries.size())));
        out.send("alert-menu-actions", ClickArguments.run(MENU + " show", "[New notice]", "green") + " "
                + ClickArguments.run(MENU + " countdown", "[Countdown]", "yellow") + " "
                + ClickArguments.run("<refresh>", "[Refresh]", "aqua"), Map.of("refresh", MENU + " " + page.number()));
        for (var entry : page.entries()) {
            out.send("alert-menu-entry", ClickArguments.suggest("/alert stop <id>", "[Stop]", "red")
                            + " <hover:show_text:\"<message> · <servers> · <id>\"><gray>[<scope>]</gray> <white><preview></white></hover>",
                    Map.of("id", entry.id(), "servers", entry.servers(), "scope", shorten(entry.servers(), 14),
                            "message", entry.title(), "preview", shorten(entry.title(), 32)));
        }
        page.controls(out, MENU);
        if (entries.isEmpty()) {
            out.send("alert-empty", "<gray>No active alert bars.</gray>", Map.of());
        } else {
            out.send("alert-menu-stop", ClickArguments.suggest("/alert stop all", "[Stop all]", "red")
                    + " <gray>Press Enter to confirm a stop.</gray>", Map.of());
        }
    }

    private static String shorten(String value, int length) {
        return value.codePointCount(0, value.length()) <= length ? value
                : value.substring(0, value.offsetByCodePoints(0, length - 1)) + "…";
    }

    private record Draft(String mode, String scope, String colour, String outputs, String duration) {
        String edit() {
            return MENU + " " + mode + " " + scope + " " + colour + " " + outputs + " " + duration;
        }

        String compose() {
            String target = scope.equals("*") ? "" : "server " + scope + " ";
            return "/alert " + target + mode + " " + duration + " " + colour + " " + outputs + " ";
        }

        boolean sends(String output) {
            return outputs.equals("all") || outputs.contains(output);
        }

        Draft targeting(String names) {
            return new Draft(mode, names, colour, outputs, duration);
        }
    }

    /** /alert menu show|countdown [scope colour outputs duration [servers page]] */
    static void edit(Dashboard.Output out, String[] args, boolean linked, List<String> names) {
        var servers = names.stream().filter(LinkAuthentication::isBackendId)
                .map(name -> name.toLowerCase(Locale.ROOT)).distinct().toList();
        var draft = parse(args, linked, servers);
        if (draft == null) {
            out.send("alert-menu-invalid", "<red>Check the selected servers and duration (e.g. 3m10s).</red> "
                    + ClickArguments.run("/alert", "[Back to alerts]", "yellow"), Map.of());
            return;
        }
        if (args.length == 8) {
            targets(out, draft, servers, args[7]);
        } else {
            editor(out, draft, linked);
        }
    }

    private static Draft parse(String[] args, boolean linked, List<String> servers) {
        String mode = args[1];
        if (!mode.equals("show") && !mode.equals("countdown")) return null;
        if (args.length == 2) return new Draft(mode, "*", "yellow", "bar,chat", "1m");
        if (args.length != 6 && !(linked && args.length == 8 && args[6].equals("servers"))) return null;
        String scope = args[2];
        if (scope.length() > MAX_SCOPE) return null;
        if (!scope.equals("*")) {
            var names = List.of(scope.split(",", -1));
            if (!linked || !servers.containsAll(names) || names.stream().distinct().count() != names.size()) return null;
        }
        int seconds = Alert.duration(args[5]);
        if (!Alert.validOptions(mode.equals("countdown"), seconds, args[3], args[4], linked)) return null;
        String duration = seconds == 0 ? "0" : (seconds >= 60 ? seconds / 60 + "m" : "")
                + (seconds % 60 == 0 ? "" : seconds % 60 + "s");
        return new Draft(mode, scope, args[3], args[4], duration);
    }

    private static void editor(Dashboard.Output out, Draft draft, boolean linked) {
        out.send("alert-menu-editor", "<gold>━━ New <mode> ━━</gold> <gray>· <duration></gray>",
                Map.of("mode", draft.mode.equals("show") ? "notice" : "countdown",
                        "duration", draft.duration.equals("0") ? "Until stopped" : draft.duration));
        var times = new StringJoiner(" ");
        var options = new ArrayList<>(PRESETS);
        if (draft.mode.equals("show")) options.add("0");
        for (String time : options) {
            var changed = new Draft(draft.mode, draft.scope, draft.colour, draft.outputs, time);
            times.add(choice(changed.edit(), time.equals("0") ? "Always" : time, time.equals(draft.duration), "white"));
        }
        times.add(ClickArguments.suggest(new Draft(draft.mode, draft.scope, draft.colour, draft.outputs, "").edit(),
                "[Custom]", "aqua") + " <gray>(3m10s)</gray>");
        row(out, "Duration", times.toString());
        var colours = new StringJoiner(" ");
        for (String colour : Alert.COLOURS) {
            var changed = new Draft(draft.mode, draft.scope, colour, draft.outputs, draft.duration);
            colours.add(choice(changed.edit(), colour, colour.equals(draft.colour), CHAT_COLOURS.getOrDefault(colour, colour)));
        }
        row(out, "Colour", colours.toString());
        var outputs = new StringJoiner(" ");
        var available = linked ? List.of("bar", "chat", "discord") : List.of("bar", "chat");
        for (String output : available) {
            boolean on = draft.sends(output);
            var selected = available.stream().filter(name -> name.equals(output) ? !on : draft.sends(name)).toList();
            String value = selected.size() == 3 ? "all" : String.join(",", selected);
            var changed = new Draft(draft.mode, draft.scope, draft.colour, value, draft.duration);
            outputs.add(choice(selected.isEmpty() ? null : changed.edit(), output, on, on ? "green" : "gray"));
        }
        row(out, "Outputs", outputs.toString());
        if (linked) {
            row(out, "Servers", ClickArguments.run(draft.edit() + " servers 1",
                    "[" + (draft.scope.equals("*") ? "All servers" : draft.scope) + "]", "aqua"));
        }
        out.send("alert-menu-write", ClickArguments.run("/alert", "[Back]", "gray") + " "
                + ClickArguments.suggest("<command>", "[Write message]", "green")
                + " <gray>Type the text and press Enter.</gray>", Map.of("command", draft.compose()));
    }

    private static void targets(Dashboard.Output out, Draft draft, List<String> servers, String requested) {
        var page = ChatPage.of(servers, requested);
        out.send("alert-menu-servers", "<gold>━━ Select servers ━━</gold> <gray>· <scope></gray>",
                Map.of("scope", draft.scope.equals("*") ? "All servers" : draft.scope));
        var selected = draft.scope.equals("*") ? List.<String>of() : List.of(draft.scope.split(","));
        for (String server : page.entries()) {
            var next = new ArrayList<>(selected);
            boolean on = next.remove(server);
            if (!on) next.add(server);
            var scope = String.join(",", next);
            if (scope.length() > MAX_SCOPE) {
                row(out, "", "<hover:show_text:\"Command too long. Remove a server first.\"><dark_gray>["
                        + server + "]</dark_gray></hover>");
                continue;
            }
            // Only the explicit All servers button may broaden an empty selection to the entire network.
            var command = draft.targeting(scope).edit() + " servers " + page.number();
            row(out, "", choice(next.isEmpty() ? null : command, server, on, on ? "green" : "gray"));
        }
        page.controls(out, draft.edit() + " servers");
        out.send("alert-menu-done", ClickArguments.run("<all>", "[All servers]", "aqua") + " "
                + ClickArguments.run("<done>", "[Done]", "green"),
                Map.of("all", draft.targeting("*").edit(), "done", draft.edit()));
    }

    private static String choice(String command, String label, boolean selected, String colour) {
        String text = "[" + (selected ? "✓ " : "") + label + "]";
        if (command != null) return ClickArguments.run(command, text, colour);
        return "<hover:show_text:\"Select another option first.\"><" + colour + ">" + text + "</" + colour + "></hover>";
    }

    private static void row(Dashboard.Output out, String label, String buttons) {
        out.send("alert-menu-options", buttons, Map.of("label", label));
    }
}
