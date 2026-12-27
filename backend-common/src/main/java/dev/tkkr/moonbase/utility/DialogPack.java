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
        DialogSettings menu;
        if (BackendLink.configured()) {
            if (linkedMenu == null) {
                BackendSettings settings;
                try (var startup = BackendLink.start(BackendSettings.UNAVAILABLE, MoonbaseLog.NONE)) {
                    settings = startup.initialSettings();
                }
                var cache = new PauseMenuCache(directory, System.getenv("MOONBASE_BACKEND_ID"), log);
                linkedMenu = cache.discover(settings);
            }
            menu = linkedMenu;
        } else {
            var settings = UtilityDefaults.standalone(directory);
            menu = settings.utilitiesEnabled() ? settings.utilities().menu() : DialogSettings.DISABLED;
        }
        return menu.enabled() ? write(directory.resolve("generated-menu"), menu) : null;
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
