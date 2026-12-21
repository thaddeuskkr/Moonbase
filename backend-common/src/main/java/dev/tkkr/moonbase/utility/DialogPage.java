package dev.tkkr.moonbase.utility;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.UUID;

/** Dialog layout. The backend replaces private routes with native click IDs before rendering. */
public final class DialogPage {
    public static final String UI = "settings ui ";
    private final JsonObject page = new JsonObject();
    private final JsonArray actions = new JsonArray();
    private final JsonArray inputs = new JsonArray();
    private final JsonArray body = new JsonArray();
    private final int width;
    private final String back;

    public DialogPage(String title, int columns, String back) {
        width = columns == 1 ? 260 : 150;
        page.addProperty("type", "minecraft:multi_action");
        page.addProperty("title", title);
        page.addProperty("columns", columns);
        page.addProperty("pause", false);
        // Leave this screen in place until the next page arrives, including over a proxy.
        page.addProperty("after_action", "none");
        page.add("actions", actions);
        page.add("inputs", inputs);
        page.add("body", body);
        this.back = back;
        // Minecraft always closes before running the exit action on Escape. Only Done belongs there.
        if (back == null) {
            var exit = button("Done", "Close this menu.", null, 200);
            exit.add("action", DialogActions.custom(DialogActions.CLOSE));
            page.add("exit_action", exit);
        }
    }

    public static DialogPage hub(DialogSettings settings, java.util.function.Predicate<String> available) {
        var page = new DialogPage(settings.title(), settings.columns(), null);
        for (String button : settings.buttons()) {
            String key = button.substring(0, button.indexOf('='));
            if (!key.equals("chat") && !key.equals("gameplay") && available.test(key)) {
                page.section(key, settings.label(key), DialogSettings.SECTIONS.get(key));
            }
        }
        if (settings.label("settings") != null && available.test("settings")) {
            page.section("settings", "Settings", "Manage your personal preferences.");
        }
        String channel = settings.label("sending");
        if (channel != null && available.test("sending")) {
            page.section("sending", channel, DialogSettings.CHANNEL_HINT);
        }
        return page;
    }

    private void section(String key, String label, String hint) {
        var entry = button(label, hint, null, width);
        entry.add("label", DialogIcon.section(key).before(literal(label)));
        entry.add("action", DialogActions.custom(DialogActions.OPEN + key));
        actions.add(entry);
    }

    private static JsonObject literal(String text) {
        var value = new JsonObject();
        value.addProperty("text", text);
        return value;
    }

    DialogPage playerTitle(UUID id) {
        page.add("title", DialogIcon.head(id).before(literal(page.get("title").getAsString())));
        return this;
    }

    public DialogPage line(String text) {
        return line(null, text);
    }

    DialogPage line(DialogIcon icon, String text) {
        return component(icon == null ? new JsonPrimitive(text) : icon.before(literal(text)));
    }

    DialogPage component(JsonElement contents) {
        JsonObject line = new JsonObject();
        line.addProperty("type", "minecraft:plain_message");
        line.add("contents", contents);
        line.addProperty("width", 310);
        body.add(line);
        return this;
    }

    public DialogPage action(String title, String tooltip, String route) {
        return action(null, title, tooltip, route);
    }

    DialogPage action(DialogIcon icon, String title, String tooltip, String route) {
        var button = button(title, tooltip, route, width);
        if (icon != null) button.add("label", icon.before(literal(title)));
        actions.add(button);
        return this;
    }

    private static JsonObject button(String title, String tooltip, String route, int width) {
        var button = new JsonObject();
        button.addProperty("label", title);
        button.addProperty("tooltip", tooltip);
        button.addProperty("width", width);
        if (route != null) button.addProperty("route", route);
        return button;
    }

    private JsonObject input(String type, String key, String label) {
        var input = new JsonObject();
        input.addProperty("type", "minecraft:" + type);
        input.addProperty("key", key);
        input.addProperty("label", label);
        inputs.add(input);
        return input;
    }

    public DialogPage toggle(String label, String state, String tooltip, String route) {
        return toggle(null, label, state, tooltip, route);
    }

    DialogPage toggle(DialogIcon icon, String label, String state, String tooltip, String route) {
        var button = button(label, tooltip, route, width);
        var title = literal(label + ": ");
        var suffix = literal(state);
        suffix.addProperty("color", state.equals("OFF") ? "red" : state.equals("Offline") ? "gray" : "green");
        var extra = new JsonArray();
        extra.add(suffix);
        title.add("extra", extra);
        button.add("label", icon == null ? title : icon.before(title));
        actions.add(button);
        return this;
    }

    public DialogPage text(String label, int length) {
        return text("name", label, length);
    }

    DialogPage password() {
        return line("Visible as you type. Use 4–64 characters without spaces.")
                .text("password", "Group Password", 64);
    }

    DialogPage text(String key, String label, int length) {
        return text(key, label, length, "");
    }

    DialogPage text(String key, String label, int length, String initial) {
        var input = input("text", key, label);
        if (!initial.isEmpty()) input.addProperty("initial", initial);
        input.addProperty("max_length", length);
        input.addProperty("width", 260);
        return this;
    }

    public DialogPage range(String key, String label, int value, int min, int max) {
        var input = input("number_range", key, label);
        input.addProperty("width", 260);
        input.addProperty("start", min);
        input.addProperty("end", max);
        input.addProperty("initial", value);
        input.addProperty("step", 1);
        return this;
    }

    public DialogPage choice(String key, String label, String selected, String... choices) {
        var input = input("single_option", key, label);
        var options = new JsonArray();
        for (int i = 0; i < choices.length; i += 2) {
            var entry = new JsonObject();
            entry.addProperty("id", choices[i]);
            var display = new JsonObject();
            display.addProperty("text", choices[i + 1]);
            entry.add("display", display);
            entry.addProperty("initial", choices[i].equals(selected));
            options.add(entry);
        }
        input.add("options", options);
        input.addProperty("width", 260);
        return this;
    }

    public String json() {
        if (back != null) {
            var buttons = new JsonArray(actions.size() + 1);
            buttons.addAll(actions);
            var previous = button("Back", "Return to the previous menu.", back, width);
            var label = literal("Back");
            label.addProperty("color", "gray");
            previous.add("label", label);
            buttons.add(previous);
            page.add("actions", buttons);
        } else if (actions.isEmpty()) {
            var close = button("Close", "Close this menu.", null, width);
            close.add("action", DialogActions.custom(DialogActions.CLOSE));
            actions.add(close);
        }
        return page.toString();
    }
}
