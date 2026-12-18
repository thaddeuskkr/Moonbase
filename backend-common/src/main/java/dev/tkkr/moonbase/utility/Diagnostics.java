package dev.tkkr.moonbase.utility;

import java.util.Map;
import java.util.function.Predicate;

/** Read-only diagnostic rows. Only the operator templates may contain formatting. */
public final class Diagnostics {
    private final Dashboard.Output out;
    private int issues;

    public Diagnostics(Dashboard.Output out, String title) {
        this.out = out;
        out.send("diagnostic-title", "<light_purple><bold>Moonbase</bold> · <title></light_purple>", Map.of("title", title));
    }

    public void row(String name, String value) {
        out.send("diagnostic-row", "  <gray><label></gray>  <white><value></white>", values(name, value));
    }

    public void check(String name, String value, boolean healthy) {
        if (healthy) {
            out.send("diagnostic-ok", "<green>✓</green> <white><label></white>  <gray><value></gray>", values(name, value));
        } else {
            issues++;
            out.send("diagnostic-warning", "<yellow>⚠ <label></yellow>  <white><value></white>", values(name, value));
        }
    }

    public void finish() {
        out.send("diagnostic-result", "<gray>Issues detected · <white><count></white></gray>",
                Map.of("count", Integer.toString(issues)));
    }

    public void player(String channel, boolean direct, boolean hidden, Predicate<String> permission) {
        row("Chat", channel + " · DMs " + (direct ? "on" : "off"));
        row("Visibility", hidden ? "Vanished" : "Visible");
        for (String node : java.util.List.of("message", "tpa", "vanish", "socialspy")) {
            String key = "moonbase.command." + node;
            row(key, permission.test(key) ? "Allowed" : "Denied");
        }
    }

    private static Map<String, String> values(String name, String value) {
        return Map.of("label", name, "value", value);
    }
}
