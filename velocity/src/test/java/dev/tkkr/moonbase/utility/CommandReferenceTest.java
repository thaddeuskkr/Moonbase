package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.velocity.discord.DiscordCommand;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandReferenceTest {
    private static String guide(String name) throws IOException {
        try (var stream = CommandReferenceTest.class.getResourceAsStream("/docs/" + name + ".md")) {
            assertNotNull(stream, name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void everyBuiltInLabelHasExplicitSyntaxAndADocumentedPermission() throws IOException {
        String commands = guide("commands");
        String permissions = guide("permissions");
        var labels = Pattern.compile("`/([a-z0-9_-]+)(?=[ `])").matcher(commands).results()
                .map(match -> match.group(1)).collect(Collectors.toSet());
        for (String name : CommandAliases.RESERVED) {
            assertTrue(labels.contains(name), name);
            assertFalse(CommandSyntax.slots(name).stream().anyMatch(slot -> slot.name().equals("args")), name);
            String permission = UtilityCommands.COMMANDS.contains(name)
                    ? "moonbase.command." + UtilityCommands.canonical(name) : ChatCommandNames.permission(name);
            assertTrue(permissions.contains("`" + permission + "`"), permission);
        }
        for (String name : List.of("doctor", "debug", "network", "reload")) {
            assertTrue(commands.contains("`/moonbase " + name), name);
            assertTrue(permissions.contains("`moonbase.command." + name + "`"), name);
        }
        for (String permission : DialogSettings.PERMISSIONS) {
            assertTrue(permissions.contains("`" + permission + "`"), permission);
        }
        assertTrue(labels.contains("discord") && permissions.contains("`moonbase.command.discord`"));
        assertFalse(CommandSyntax.slots("discord").stream().anyMatch(slot -> slot.name().equals("args")));
    }

    @Test
    void targetPermissionsIncludeSinglePlayerAndWildcardGrants() throws IOException {
        String permissions = guide("permissions");
        for (String name : CommandAliases.RESERVED) {
            String command = CommandSyntax.command(name);
            if (!name.equals(command)) continue;
            if (CommandSyntax.slots(name).stream().anyMatch(slot -> slot.kind() == CommandSyntax.Kind.TARGET
                    || slot.kind() == CommandSyntax.Kind.HOME && !name.equals("sharehome"))
                    || name.equals("tp") || name.equals("playtime")) {
                assertTrue(permissions.contains("`moonbase.command." + name + ".others`"), name);
            }
            if (UtilityCommands.TARGETED.contains(name) || List.of("channel", "give", "exp").contains(name)) {
                assertTrue(permissions.contains("`moonbase.command." + name + ".all`"), name);
            }
        }
    }

    @Test
    void discordSlashCommandsAreDocumented() throws IOException {
        String commands = guide("commands");
        String discord = commands.substring(commands.indexOf("## Discord"));
        for (var command : DiscordCommand.values()) {
            String name = command.name().toLowerCase(Locale.ROOT);
            assertTrue(discord.contains("`/" + name), name);
        }
    }
}
