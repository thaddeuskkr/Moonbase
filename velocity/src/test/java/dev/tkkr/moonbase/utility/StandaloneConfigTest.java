package dev.tkkr.moonbase.utility;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StandaloneConfigTest {
    @TempDir Path directory;

    @Test
    void createsOnlyLocalSectionsAndReloadsNestedSettings() throws Exception {
        var settings = UtilityDefaults.standalone(directory);
        assertEquals(UtilitySettings.DEFAULTS, settings.utilities());
        assertEquals(Announcements.DISABLED, settings.announcements());
        assertFalse(Files.exists(directory.resolve("config.properties")));
        Path config = directory.resolve("config.yml");
        Path messages = directory.resolve("messages.yml");
        String yaml = Files.readString(config);
        String replies = Files.readString(messages);
        assertTrue(yaml.contains("delay-seconds: 0"));
        assertTrue(yaml.contains("command-restrictions:"));
        assertTrue(yaml.contains("announcements:"));
        assertFalse(yaml.contains("cross-server:"));
        assertFalse(yaml.contains("server-vanilla-overrides:"));
        assertFalse(yaml.contains("backend-link:"));
        assertFalse(yaml.contains("discord:"));
        assertFalse(replies.contains("cross-server-disabled:"));
        assertTrue(replies.contains("standalone-chat:"));
        assertEquals(settings, UtilityDefaults.standalone(directory));
        assertEquals(yaml, Files.readString(config));
        assertEquals(replies, Files.readString(messages));

        Files.writeString(config, yaml.replace("delay-seconds: 0", "delay-seconds: 4")
                .replace("limits: {}", "limits: {vip: 8}")
                .replace("disabled: []", "disabled: [test]")
                .replace("command-aliases: {}", "command-aliases: {visit: 'home camp'}")
                .replace("messages: []", "messages:\n  - text: |-\n      First\n      Second\n    prefix: '>> '"));
        var changed = UtilityDefaults.standalone(directory);
        assertEquals(4, changed.utilities().teleport().delaySeconds());
        assertEquals(8, changed.utilities().homes().limits().get("vip"));
        assertEquals(Set.of("/test"), changed.commands().disabled());
        assertEquals("home camp", changed.aliases().get("visit").orElseThrow().run());
        assertEquals(List.of("First", "Second"), changed.announcements().messages().getFirst().lines());
    }

    @Test
    void upgradesTheBundledItemLimitOnceAndRetainsAnExplicitOneStackLimit() throws Exception {
        var config = directory.resolve("config.yml");
        Files.writeString(config, """
                utilities:
                  # Keep my note
                  # Most items /item and /give hand out at once, up to 2304.
                  max-item-amount: 64 # per player
                """);
        assertEquals(2304, UtilityDefaults.standalone(directory).utilities().maxItemAmount());
        String upgraded = Files.readString(config);
        assertTrue(upgraded.contains("# Keep my note"));
        assertTrue(upgraded.contains("max-item-amount: 2304 # per player"));
        assertFalse(upgraded.contains("Most items /item"));
        Files.writeString(config, upgraded.replace("max-item-amount: 2304", "max-item-amount: 64"));
        assertEquals(64, UtilityDefaults.standalone(directory).utilities().maxItemAmount());
    }

    @Test
    void migratesClickToSitDefaultsAndPreservesAnEmptyList() throws Exception {
        var defaults = UtilityDefaults.standalone(directory).utilities();
        assertTrue(defaults.canSitOn("minecraft:oak_stairs", true, false));
        assertTrue(defaults.canSitOn("minecraft:stone_slab", false, true));
        assertTrue(defaults.canSitOn("minecraft:white_carpet", false, false));
        assertFalse(defaults.canSitOn("minecraft:stone", false, false));
        var path = directory.resolve("config.yml");
        var yaml = Files.readString(path);
        Files.writeString(path, yaml.replace("sit-blocks: [stairs, slabs, carpets]", "sit-blocks: []"));
        assertTrue(UtilityDefaults.standalone(directory).utilities().sitBlocks().isEmpty());
        Files.writeString(path, yaml.replace("sit-blocks: [stairs, slabs, carpets]", "# custom comment"));
        assertEquals(defaults, UtilityDefaults.standalone(directory).utilities());
        assertTrue(Files.readString(path).contains("# custom comment"));
    }

    @Test
    void importsLegacyValuesOnceAndKeepsTheOriginalBytesEvenWithAnOlderBackup() throws Exception {
        var path = directory.resolve("config.properties");
        String original = """
                # My old settings
                prefix=Moon ☾\\u0020
                vanilla-overrides=gamemode,give,time,weather,clear,xp,enchant,tp,list
                timezone=Asia/Singapore
                teleport.delay-seconds=6
                disabled-commands=near, tpa
                homes.limit.vip=7
                rules=First: one\\n# second
                preferences-off=joins,leaves
                command-restrictions.hidden=//br,help
                command-alias.visit=home <player>:base
                command-alias.visit.usage=<player>
                command-alias.visit.permission=server.visit
                announcements.enabled=true
                announcements.message.10=last
                announcements.message.2=one\\ntwo
                announcements.message.2.prefix=Hi\\u0020
                announcements.message.2.format=<prefix> <message>
                message.standalone-chat=<sender> says: <message>
                message.help=hello\\nworld
                message.extra=on
                """;
        Files.writeString(path, original);
        Files.writeString(directory.resolve("config.properties.bak"), "older");
        var migrated = UtilityDefaults.standalone(directory);
        assertFalse(Files.exists(path));
        assertEquals("older", Files.readString(directory.resolve("config.properties.bak")));
        assertEquals(original, Files.readString(directory.resolve("config.properties.bak.1")));
        assertEquals("Moon ☾ ", migrated.prefix());
        assertTrue(migrated.overrides("help"));
        assertEquals("Asia/Singapore", migrated.utilities().timezone().getId());
        assertEquals(6, migrated.utilities().teleport().delaySeconds());
        assertEquals(7, migrated.utilities().homes().limits().get("vip"));
        assertEquals(Set.of("joins", "leaves"), migrated.utilities().preferencesOff());
        assertEquals(List.of("First: one", "# second"), migrated.utilities().rules());
        assertEquals(Set.of("//br", "/help"), migrated.commands().hidden());
        assertEquals("server.visit", migrated.aliases().get("visit").orElseThrow().permission());
        assertEquals("home Alex:base", migrated.aliases().get("visit").orElseThrow().expand("Alex").orElseThrow());
        assertEquals("Hi ", migrated.announcements().messages().getFirst().prefix());
        assertEquals("last", migrated.announcements().messages().getLast().text());
        assertEquals("<sender> says: <message>", migrated.messages().get("standalone-chat"));
        assertEquals("hello\nworld", migrated.messages().get("help"));
        assertEquals("on", migrated.messages().get("extra"));
        assertEquals(migrated, UtilityDefaults.standalone(directory));
    }

    @Test
    void yamlWinsForAnExistingFileAndOnlyMissingFileIsImported() throws Exception {
        Files.writeString(directory.resolve("config.properties"), "vanilla-overrides=gamemode,tp\nprefix=old\n");
        Files.writeString(directory.resolve("messages.yml"), "response-prefix: 'mine'\nbackend: {}\n");
        var settings = UtilityDefaults.standalone(directory);
        assertEquals("mine", settings.prefix());
        assertEquals(Set.of("gamemode", "tp"), settings.vanillaOverrides());
        assertEquals(settings, UtilityDefaults.standalone(directory));
    }

    @Test
    void existingConfigHasPriorityOverLegacySettingsWhenOnlyMessagesAreMissing() throws Exception {
        Files.writeString(directory.resolve("config.properties"), "timezone=old/invalid\nmessage.help=My commands\n");
        Files.writeString(directory.resolve("config.yml"), "utilities: {timezone: Asia/Singapore}\n");
        var settings = UtilityDefaults.standalone(directory);
        assertEquals("Asia/Singapore", settings.utilities().timezone().getId());
        assertEquals("My commands", settings.messages().get("help"));
    }

    @Test
    void expandsInlineMapsWithCommentsAndPlacesNewKeysBetweenTheirNeighbours() throws Exception {
        Path config = directory.resolve("config.yml");
        Path messages = directory.resolve("messages.yml");
        Files.writeString(config, "utilities: {motd-on-join: true, playtime-top-page-size: 5} # my utilities\n");
        Files.writeString(messages, "backend: {help: 'Try /rules'} # my replies\n");
        var settings = UtilityDefaults.standalone(directory);
        assertEquals("Try /rules", settings.messages().get("help"));
        String yaml = Files.readString(config);
        assertTrue(yaml.contains("# my utilities"));
        assertTrue(yaml.indexOf("motd-on-join: true") < yaml.indexOf("timezone: UTC"));
        assertTrue(yaml.indexOf("timezone: UTC") < yaml.indexOf("playtime-top-page-size: 5"));
        assertTrue(Files.readString(messages).contains("# my replies"));
        assertEquals(settings, UtilityDefaults.standalone(directory));
        assertEquals(yaml, Files.readString(config));
    }

    @Test
    void restoringADeletedKeyDoesNotDuplicateItsDocumentation() throws Exception {
        UtilityDefaults.standalone(directory);
        Path config = directory.resolve("config.yml");
        String initial = Files.readString(config);
        Files.writeString(config, initial.replace("  timezone: UTC\n", ""));
        assertFalse(Files.readString(config).contains("timezone: UTC"));
        UtilityDefaults.standalone(directory);
        assertEquals(initial, Files.readString(config));
    }

    @Test
    void validatesBothDocumentsBeforeSavingAndKeepsLegacyOnFailure() throws Exception {
        Path legacy = directory.resolve("config.properties");
        Path config = directory.resolve("config.yml");
        Path messages = directory.resolve("messages.yml");
        Files.writeString(legacy, "teleport.delay-seconds=bad\n");
        assertThrows(IOException.class, () -> UtilityDefaults.standalone(directory));
        assertFalse(Files.exists(config));
        assertFalse(Files.exists(messages));
        assertTrue(Files.exists(legacy));
        Files.writeString(legacy, "timezone=UTC\n");
        Files.writeString(messages, "backend:\n  help: []\n");
        assertThrows(IOException.class, () -> UtilityDefaults.standalone(directory));
        assertFalse(Files.exists(config));
        assertEquals("backend:\n  help: []\n", Files.readString(messages));
        assertTrue(Files.exists(legacy));
        Files.writeString(config, "utilities: {timezone: UTC, timezone: UTC}\n");
        assertThrows(IOException.class, () -> UtilityDefaults.standalone(directory));
    }
}
