package dev.tkkr.moonbase.utility;

import java.util.Map;

final class SettingsChat {
    private SettingsChat() {}

    static void action(Dashboard.Output out, String command, String label) {
        out.send("settings-action", "<click:run_command:\"<command>\"><green>[<label>]</green></click>",
                Map.of("command", command, "label", label));
    }

    static void suggest(Dashboard.Output out, String command, String label) {
        out.send("settings-suggest", "<click:suggest_command:\"<command>\"><yellow>[<label>]</yellow></click>",
                Map.of("command", command, "label", label));
    }

    static void line(Dashboard.Output out, String text) {
        out.send("settings-info", "<gray><text></gray>", Map.of("text", text));
    }
}
