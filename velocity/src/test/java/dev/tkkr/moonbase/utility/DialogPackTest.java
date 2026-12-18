package dev.tkkr.moonbase.utility;

import com.google.gson.JsonParser;
import dev.tkkr.moonbase.link.BackendSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DialogPackTest {
    @Test
    void menuSurvivesStandaloneMigrationAndTheLinkWithoutRestoringRemovedSections(@TempDir Path directory) throws Exception {
        Files.writeString(directory.resolve("config.yml"), """
                utilities:
                  settings-menu:
                    title: 'tkMC "Settings"'
                    columns: 1
                    buttons: [gameplay=My game, homes=Bases]
                    server-links: true
                    quick-actions: true
                """);
        var settings = UtilityDefaults.standalone(directory);
        var menu = BackendSettings.decode(settings.encode()).utilities().menu();
        assertEquals(UtilityDefaults.standalone(directory).utilities().menu(), menu);
        assertEquals(List.of("gameplay"), menu.submenus());
        assertEquals("My game", menu.label("gameplay"));
        var pack = DialogPack.write(directory.resolve("menu"), menu);
        var hub = JsonParser.parseString(Files.readString(pack.resolve("data/moonbase/dialog/settings.json"))).getAsJsonObject();
        assertEquals("tkMC \"Settings\"", hub.get("title").getAsString());
        assertEquals(1, hub.get("columns").getAsInt());
        assertEquals("none", hub.get("after_action").getAsString());
        assertFalse(hub.get("pause").getAsBoolean());
        assertEquals(DialogActions.CLOSE, hub.getAsJsonObject("exit_action").getAsJsonObject("action").get("id").getAsString());
        var actions = hub.getAsJsonArray("actions");
        assertEquals(2, actions.size());
        assertFalse(hub.toString().contains("run_command"));
        var open = actions.get(1).getAsJsonObject().getAsJsonObject("action");
        assertEquals("minecraft:dynamic/custom", open.get("type").getAsString());
        assertEquals("moonbase:menu/open/settings", open.get("id").getAsString());
        var settingsButton = actions.get(1).getAsJsonObject().getAsJsonObject("label");
        var homes = actions.get(0).getAsJsonObject().getAsJsonObject("label");
        assertEquals("minecraft:items", settingsButton.get("atlas").getAsString());
        assertEquals("minecraft:item/comparator", settingsButton.get("sprite").getAsString());
        assertEquals("minecraft:item/oak_door", homes.get("sprite").getAsString());
        assertEquals("Settings", settingsButton.getAsJsonArray("extra").get(1).getAsJsonObject().get("text").getAsString());
        assertEquals("Bases", homes.getAsJsonArray("extra").get(1).getAsJsonObject().get("text").getAsString());
        assertEquals("Manage your personal preferences.", actions.get(1).getAsJsonObject().get("tooltip").getAsString());
        assertEquals("Save locations and teleport back to them.", actions.get(0).getAsJsonObject().get("tooltip").getAsString());
        assertFalse(hub.getAsJsonObject("exit_action").get("tooltip").getAsString().isBlank());
        var tags = pack.resolve("data/minecraft/tags/dialog");
        assertTrue(Files.readString(tags.resolve("pause_screen_additions.json")).contains("minecraft:server_links"));
        assertTrue(Files.readString(tags.resolve("quick_actions.json")).contains("moonbase:settings"));
        DialogPack.write(pack, DialogSettings.DEFAULTS);
        var defaults = JsonParser.parseString(Files.readString(pack.resolve("data/moonbase/dialog/settings.json"))).getAsJsonObject();
        assertEquals(2, defaults.get("columns").getAsInt());
        var buttons = defaults.getAsJsonArray("actions");
        assertEquals(8, buttons.size());
        assertEquals(DialogActions.OPEN + "settings", buttons.get(6).getAsJsonObject().getAsJsonObject("action").get("id").getAsString());
        var channel = buttons.get(7).getAsJsonObject();
        assertEquals(DialogActions.OPEN + "sending", channel.getAsJsonObject("action").get("id").getAsString());
        assertEquals("minecraft:item/feather", channel.getAsJsonObject("label").get("sprite").getAsString());
        assertTrue(channel.get("label").toString().contains("Change Channel"));
        assertFalse(Files.readString(tags.resolve("quick_actions.json")).contains("moonbase:settings"));
    }

    @Test
    void previousDefaultMenusUpgradeWithoutOverwritingCustomTitles(@TempDir Path directory) throws Exception {
        for (String buttons : List.of(
                "homes=Homes, stats=Player stats, leaders=Leaderboards, teleport=Teleport settings, chat=Chat settings, gameplay=Gameplay settings",
                "homes=Homes, stats=Player stats, leaders=Leaderboards, teleport=Teleport settings, friends=Friends, groups=Groups, chat=Chat settings, gameplay=Gameplay settings",
                "homes=Homes, stats=Player Stats, leaders=Leaderboards, teleport=Teleport Settings, friends=Friends, groups=Groups, chat=Chat Settings, gameplay=Gameplay Settings")) {
            Files.writeString(directory.resolve("config.yml"), """
                    utilities:
                      settings-menu:
                        title: tkMC Settings
                        buttons: [%s]
                    """.formatted(buttons));
            var menu = UtilityDefaults.standalone(directory).utilities().menu();
            assertEquals("tkMC Settings", menu.title());
            assertEquals(DialogSettings.DEFAULTS.buttons(), menu.buttons());
        }
    }

    @Test
    void leaderboardAlwaysRequestsTenRowsAndKeepsThePeriodWhenPaging() {
        var requested = new java.util.ArrayList<List<Object>>();
        var pages = new java.util.ArrayList<String>();
        var controls = (SettingsPanel.Controls) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SettingsPanel.Controls.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "available", "canOpen" -> true;
                    case "ranking" -> {
                        requested.add(List.of(args));
                        yield java.util.concurrent.CompletableFuture.completedFuture(
                                new PlayerActivity.Ranking("all", 21, List.of(), null));
                    }
                    case "show" -> {
                        pages.add((String) args[0]);
                        yield java.util.concurrent.CompletableFuture.completedFuture(null);
                    }
                    default -> throw new AssertionError(method.getName());
                });
        var dialogs = new SettingsDialogs(java.util.UUID.randomUUID(), null, controls, DialogSettings.DEFAULTS);
        dialogs.open(new String[]{"leaders", "-week", "2"}, null).toCompletableFuture().join();
        assertEquals(List.of(List.of("-week", 10, 10)), requested);
        var page = pages.getLast();
        assertTrue(page.contains("Page 2 of 3"));
        assertTrue(page.contains("leaders -week 1"));
        assertTrue(page.contains("leaders -week 3"));
        assertFalse(page.contains("number_range"));
        dialogs.open(new String[]{"leaders", "-week", "1", "20"}, null).toCompletableFuture().join();
        assertEquals(1, requested.size());
        assertTrue(pages.getLast().contains("unavailable"));
    }

    @Test
    void onlyKnownDistinctSectionsCanBeRegistered() {
        for (var buttons : List.of(List.of("homes=A", "homes=B"), List.of("run=Arbitrary command"), List.of("chat="))) {
            assertThrows(IllegalArgumentException.class, () -> new DialogSettings(true, "Menu", 2, false, false, buttons));
        }
    }
}
