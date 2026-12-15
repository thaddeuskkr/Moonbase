package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.link.BackendSettings;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandRestrictionsTest {
    private static final Predicate<String> NOBODY = permission -> false;

    private static CommandRestrictions rules(String disabled, String plugins, String hidden) {
        Properties values = new Properties();
        values.setProperty("command-restrictions.disabled", disabled);
        values.setProperty("command-restrictions.disabled-plugins", plugins);
        values.setProperty("command-restrictions.hidden", hidden);
        return CommandRestrictions.read(values);
    }

    @Test
    void disablesCommandsUnderEveryNamespace() {
        var rules = rules("help, Minecraft:Seed", "", "");

        assertTrue(rules.blocks("help", List.of(), NOBODY) && rules.blocks("minecraft:help", List.of(), NOBODY));
        assertTrue(rules.blocks("bukkit:help", List.of(), NOBODY) && rules.blocks("HELP", List.of(), NOBODY));
        assertTrue(rules.blocks("minecraft:seed", List.of(), NOBODY));
        assertFalse(rules.blocks("seed", List.of(), NOBODY) || rules.blocks("helpop", List.of(), NOBODY));
        assertTrue(rules.hides("help", List.of(), NOBODY));
    }

    @Test
    void namesCommandsAsPlayersTypeThem() {
        var rules = rules("/help,//br", "", "");

        assertEquals(Set.of("/help", "//br"), rules.disabled());
        assertTrue(rules.blocks("/br", List.of(), NOBODY) && rules.blocks("worldedit:/br", List.of(), NOBODY));
        assertFalse(rules.blocks("br", List.of(), NOBODY));
        assertTrue(rules("/br", "", "").blocks("br", List.of(), NOBODY));
    }

    @Test
    void eachDisabledCommandHasItsOwnPermission() {
        var rules = rules("help,//br", "", "");

        assertEquals("moonbase.allow.command.help", CommandRestrictions.commandPermission("/help"));
        assertEquals("moonbase.allow.command./br", CommandRestrictions.commandPermission("//br"));
        assertFalse(rules.blocks("help", List.of(), "moonbase.allow.command.help"::equals));
        assertTrue(rules.blocks("/br", List.of(), "moonbase.allow.command.help"::equals));
        assertFalse(rules.hides("minecraft:help", List.of(), "moonbase.allow.command.help"::equals));
    }

    @Test
    void disablesEveryCommandOfAPluginUnlessAllowed() {
        var rules = rules("", "WorldEdit", "");

        assertTrue(rules.needsOwners());
        assertTrue(rules.blocks("/br", List.of("worldedit"), NOBODY));
        assertTrue(rules.blocks("/wand", List.of("WorldEdit"), NOBODY));
        assertTrue(rules.blocks("worldedit:/br", List.of(), NOBODY));
        assertFalse(rules.blocks("spawn", List.of("essentials"), NOBODY));
        assertFalse(rules.blocks("/br", List.of("worldedit"), "moonbase.allow.plugin.worldedit"::equals));
    }

    @Test
    void everyRuleThatDisablesACommandMustAllowIt() {
        var rules = rules("//br", "worldedit", "");

        assertTrue(rules.blocks("/br", List.of("worldedit"), "moonbase.allow.plugin.worldedit"::equals));
        assertFalse(rules.blocks("/br", List.of("worldedit"), permission -> true));
    }

    @Test
    void hiddenCommandsStayRunnable() {
        var rules = rules("", "", "//br,we");

        assertTrue(rules.active() && !rules.needsOwners());
        assertTrue(rules.hides("/br", List.of(), NOBODY) && rules.hides("we", List.of(), NOBODY));
        assertFalse(rules.blocks("/br", List.of(), NOBODY));
        assertFalse(rules.hides("/br", List.of(), CommandRestrictions.SEE_HIDDEN::equals));
        assertFalse(CommandRestrictions.NONE.active());
    }

    @Test
    void rejectsEntriesThatAreNotNames() {
        assertThrows(IllegalArgumentException.class, () -> rules("tp a", "", ""));
        assertThrows(IllegalArgumentException.class, () -> rules("", "", "minecraft:"));
        assertThrows(IllegalArgumentException.class, () -> rules("/", "", ""));
        assertThrows(IllegalArgumentException.class, () -> rules("", "world:edit", ""));
    }

    @Test
    void travelToLinkedBackends() throws Exception {
        var rules = rules("help", "worldedit", "//br");
        var decoded = BackendSettings.decode(new BackendSettings("", true, Map.of(), Set.of(),
                UtilitySettings.DEFAULTS, Announcements.DISABLED, rules).encode());

        assertEquals(rules, decoded.commands());
        assertTrue(decoded.commands().hides("/br", List.of(), NOBODY));
        assertEquals(CommandRestrictions.NONE,
                BackendSettings.decode(new BackendSettings("", true, Map.of()).encode()).commands());
    }

    @Test
    void moonbaseDisabledCommandsStayAMoonbaseSetting() {
        Properties values = new Properties();
        values.setProperty("disabled-commands", "seed");
        assertThrows(IllegalArgumentException.class, () -> UtilitySettings.read(values));
    }
}
