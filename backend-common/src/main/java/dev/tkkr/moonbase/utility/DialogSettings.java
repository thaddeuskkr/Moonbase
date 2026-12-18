package dev.tkkr.moonbase.utility;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** The order of the buttons is also the order in the pause-screen data pack. */
public record DialogSettings(boolean enabled, String title, int columns, boolean quickActions, boolean serverLinks,
                             List<String> buttons) {
    static final Map<String, String> SECTIONS = Map.of(
            "homes", "Save locations and teleport back to them.",
            "stats", "See your stats or look up another player.",
            "leaders", "Compare playtime across the server.",
            "teleport", "Choose a player and request a teleport.",
            "friends", "Find friends and manage requests.",
            "groups", "Create, join and manage groups.",
            "chat", "Choose which messages and alerts you receive.",
            "gameplay", "Adjust your HUD, alerts and world view.");

    static final String CHANNEL_HINT = "Choose where your messages go.";

    public static final String PERMISSION = "moonbase.settings";
    public static final java.util.Set<String> PERMISSIONS = java.util.stream.Stream.concat(
            java.util.stream.Stream.of(PERMISSION), SECTIONS.keySet().stream().map(DialogSettings::permission))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    private static String permission(String section) {
        return PERMISSION + "." + (section.equals("leaders") ? "leaderboards" : section);
    }

    /** Check the parent separately so a section grant cannot override a menu denial. */
    public static boolean permitted(String section, java.util.function.Predicate<String> allowed) {
        return SECTIONS.containsKey(section) && allowed.test(PERMISSION) && allowed.test(permission(section));
    }

    public static final DialogSettings DEFAULTS = new DialogSettings(true, "Moonbase", 2, false, false,
            List.of("homes=Homes", "stats=Player Stats", "leaders=Leaderboards", "teleport=Teleport",
                    "friends=Friends", "groups=Groups", "chat=Chat Settings", "gameplay=Gameplay Settings"));

    public static final DialogSettings DISABLED = new DialogSettings(false, DEFAULTS.title, DEFAULTS.columns,
            false, false, DEFAULTS.buttons);

    public DialogSettings {
        buttons = List.copyOf(buttons);
        if (!valid(title) || columns < 1 || columns > 2 || buttons.isEmpty()) {
            throw new IllegalArgumentException("Invalid settings-menu title, columns or buttons");
        }
        var seen = new HashSet<String>();
        for (String button : buttons) {
            String[] parts = button.split("=", 2);
            if (parts.length != 2 || !SECTIONS.containsKey(parts[0])
                    || !seen.add(parts[0]) || !valid(parts[1])) {
                throw new IllegalArgumentException("Invalid or duplicate settings-menu button: " + button);
            }
        }
    }

    private static boolean valid(String text) {
        return text != null && !text.isBlank() && text.length() <= 48 && !text.contains(",")
                && text.chars().noneMatch(Character::isISOControl);
    }

    // Keep the configured section order and permissions when grouping the personal settings.
    List<String> submenus() {
        return buttons.stream().map(button -> button.substring(0, button.indexOf('=')))
                .map(key -> switch (key) {
                    case "teleport", "friends" -> key + "-settings";
                    case "chat", "gameplay" -> key;
                    default -> "";
                }).filter(key -> !key.isEmpty()).toList();
    }

    public String label(String key) {
        if (key.equals("settings")) return submenus().isEmpty() ? null : "Settings";
        if (key.equals("teleport-settings")) return label("teleport") == null ? null : "Teleport Settings";
        if (key.equals("sending")) return label("chat") == null ? null : "Change Channel";
        if (key.equals("friends-settings")) return label("friends") == null ? null : "Friends Settings";
        for (String button : buttons) {
            if (button.startsWith(key + "=")) return button.substring(key.length() + 1);
        }
        return null;
    }

    void write(Properties values) {
        values.setProperty("settings-menu.enabled", Boolean.toString(enabled));
        values.setProperty("settings-menu.title", title);
        values.setProperty("settings-menu.columns", Integer.toString(columns));
        values.setProperty("settings-menu.quick-actions", Boolean.toString(quickActions));
        values.setProperty("settings-menu.server-links", Boolean.toString(serverLinks));
        values.setProperty("settings-menu.buttons", String.join(",", buttons));
    }

    static DialogSettings read(Properties values) {
        return new DialogSettings(UtilitySettings.flag(values, "settings-menu.enabled", DEFAULTS.enabled),
                values.getProperty("settings-menu.title", DEFAULTS.title),
                UtilitySettings.number(values, "settings-menu.columns", DEFAULTS.columns),
                UtilitySettings.flag(values, "settings-menu.quick-actions", DEFAULTS.quickActions),
                UtilitySettings.flag(values, "settings-menu.server-links", DEFAULTS.serverLinks),
                List.of(values.getProperty("settings-menu.buttons", String.join(",", DEFAULTS.buttons)).split(",", -1)));
    }
}
