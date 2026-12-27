package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.link.BackendSettings;
import dev.tkkr.moonbase.link.MoonbaseLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PauseMenuCacheTest {
    @TempDir Path directory;

    private final DialogSettings custom = new DialogSettings(true, "Players ★", 1, true, true,
            List.of("friends=My Friends", "homes=My Homes"));

    private PauseMenuCache cache() {
        return new PauseMenuCache(directory, "lobby", MoonbaseLog.NONE);
    }

    private BackendSettings linked(DialogSettings menu) {
        var values = new Properties();
        menu.write(values);
        return new BackendSettings("", true, Map.of(), Set.of(), UtilitySettings.read(values));
    }

    @Test
    void offlineDiscoveryCanRebuildThePackFromOnlyTheLastVerifiedMenu() throws Exception {
        assertEquals(DialogSettings.DISABLED, cache().discover(BackendSettings.UNAVAILABLE));
        assertEquals(custom, cache().discover(linked(custom)));
        var offline = cache().discover(BackendSettings.UNAVAILABLE);
        assertEquals(custom, offline);
        var pack = DialogPack.write(directory.resolve("generated-menu"), offline);
        var tags = pack.resolve("data/minecraft/tags/dialog");
        assertTrue(Files.readString(tags.resolve("pause_screen_additions.json")).contains("minecraft:server_links"));
        assertTrue(Files.readString(tags.resolve("quick_actions.json")).contains("moonbase:settings"));
        var hub = Files.readString(pack.resolve("data/moonbase/dialog/settings.json"));
        assertTrue(hub.contains("My Friends") && hub.indexOf("My Friends") < hub.indexOf("My Homes"));

        assertEquals(DialogSettings.DISABLED,
                new PauseMenuCache(directory, "other", MoonbaseLog.NONE).discover(BackendSettings.UNAVAILABLE));
        assertEquals(DialogSettings.DEFAULTS, cache().discover(linked(DialogSettings.DEFAULTS)));
        assertEquals(DialogSettings.DEFAULTS, cache().discover(BackendSettings.UNAVAILABLE));
    }

    @Test
    void lateSettingsSurviveAnOutageAndExplicitDisableSupersedesAnEnabledMenu() {
        var live = cache();
        for (var disabled : List.of(linked(DialogSettings.DISABLED), new BackendSettings("", false, Map.of()))) {
            live.remember(linked(custom));
            live.remember(BackendSettings.UNAVAILABLE);
            assertEquals(custom, cache().discover(BackendSettings.UNAVAILABLE));
            live.remember(disabled);
            assertEquals(DialogSettings.DISABLED, cache().discover(BackendSettings.UNAVAILABLE));
        }
    }

    @Test
    void corruptOrIncompleteCacheCannotRestoreDefaultsAndDoesNotBlockFreshSettings() throws Exception {
        var file = directory.resolve("pause-menu-cache.properties");
        for (String contents : List.of("", "backend=lobby\nsettings-menu.title=Only a title", "settings-menu.columns=bad")) {
            Files.writeString(file, contents);
            assertEquals(DialogSettings.DISABLED, cache().discover(BackendSettings.UNAVAILABLE));
            assertEquals(custom, cache().discover(linked(custom)));
            assertEquals(custom, cache().discover(BackendSettings.UNAVAILABLE));
        }
        assertEquals(DialogSettings.DEFAULTS, UtilityDefaults.standalone(directory).utilities().menu());
    }

    @Test
    void cacheWriteFailureDoesNotPreventUsingTheLiveMenu() throws Exception {
        var file = Files.createDirectory(directory.resolve("pause-menu-cache.properties"));
        var live = cache();
        assertEquals(custom, live.discover(linked(custom)));
        Files.delete(file);
        live.remember(linked(custom));
        assertEquals(custom, cache().discover(BackendSettings.UNAVAILABLE));
    }
}
