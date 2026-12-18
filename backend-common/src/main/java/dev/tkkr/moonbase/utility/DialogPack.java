package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.link.BackendSettings;
import dev.tkkr.moonbase.link.MoonbaseLog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Discover before the world loads. No player state or operator commands are put in the pack. */
public final class DialogPack {
    private DialogPack() {}

    // Data packs can be rediscovered during /reload. Never POST an empty compatibility report over a live one.
    private static DialogSettings linkedMenu;

    public static synchronized Path discover(Path directory, MoonbaseLog log) throws IOException {
        if (BackendLink.configured() && linkedMenu != null) {
            return linkedMenu.enabled() ? write(directory.resolve("generated-menu"), linkedMenu) : null;
        }
        BackendSettings settings = UtilityDefaults.standalone(directory);
        if (BackendLink.configured()) {
            try (var startup = BackendLink.start(settings, MoonbaseLog.NONE)) {
                settings = startup.initialSettings();
            }
            if (settings == BackendSettings.UNAVAILABLE) {
                log.warn("Velocity settings unavailable during data pack discovery. Restart the backend to enable the pause menu.");
                linkedMenu = DialogSettings.DISABLED;
                return null;
            }
            linkedMenu = settings.utilitiesEnabled() ? settings.utilities().menu() : DialogSettings.DISABLED;
        }
        if (!settings.utilitiesEnabled() || !settings.utilities().menu().enabled()) return null;
        return write(directory.resolve("generated-menu"), settings.utilities().menu());
    }

    static Path write(Path pack, DialogSettings menu) throws IOException {
        Path tags = Files.createDirectories(pack.resolve("data/minecraft/tags/dialog"));
        Path dialogs = Files.createDirectories(pack.resolve("data/moonbase/dialog"));
        Files.writeString(pack.resolve("pack.mcmeta"), """
                {"pack":{"description":"Moonbase player menu","min_format":101,"max_format":129}}
                """);
        Files.writeString(dialogs.resolve("settings.json"), DialogPage.hub(menu, key -> true).json());
        String entry = "\"moonbase:settings\"";
        Files.writeString(tags.resolve("pause_screen_additions.json"),
                "{\"values\":[" + entry + (menu.serverLinks() ? ",\"minecraft:server_links\"" : "") + "]}");
        Files.writeString(tags.resolve("quick_actions.json"), "{\"values\":[" + (menu.quickActions() ? entry : "") + "]}");
        return pack;
    }
}
