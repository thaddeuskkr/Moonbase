package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.link.BackendSettings;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandAliasesTest {
    @Test
    void fillsNamedArgumentsAndKeepsTheRestOfTheLine() {
        var devmail = CommandAliases.alias("devmail", "<message...>", "/mail send tkkr <message>", null);

        assertEquals("/devmail <message...>", devmail.usage());
        assertEquals(Optional.of("mail send tkkr the  bridge is down"), devmail.expand("  the  bridge is down "));
        assertEquals(Optional.empty(), devmail.expand(""));
    }

    @Test
    void optionalArgumentsUseTheirDefaultOrDisappear() {
        var visit = CommandAliases.alias("visit", "<player> [home=main]", "home <player>:<home>", null);
        var gift = CommandAliases.alias("gift", "<item> [amount] [player]", "give <player> <item> <amount>", null);

        assertEquals("/visit <player> [home=main]", visit.usage());
        assertEquals(Optional.of("home Steve:main"), visit.expand("Steve"));
        assertEquals(Optional.of("home Steve:base"), visit.expand("Steve base"));
        assertEquals(Optional.empty(), visit.expand("Steve base extra"));
        assertEquals(Optional.of("give diamond"), gift.expand("diamond"));
        assertEquals(Optional.of("give Alex diamond 3"), gift.expand("diamond 3 Alex"));
    }

    @Test
    void withoutUsageTypedWordsFollowTheCommand() {
        var gmc = CommandAliases.alias("gmc", null, "gamemode creative", null);

        assertEquals(Optional.of("gamemode creative"), gmc.expand(""));
        assertEquals(Optional.of("gamemode creative Steve"), gmc.expand("Steve"));
        assertEquals("/gmc [arguments...]", gmc.usage());
    }

    @Test
    void playerTextIsNeverTreatedAsAPlaceholder() {
        var shout = CommandAliases.alias("shout", "<target> <message...>", "broadcast <red><target>: <message>",
                null);

        assertEquals(Optional.of("broadcast <red><message>: <target> $1 \\"), shout.expand("<message> <target> $1 \\"));
    }

    @Test
    void rejectsMalformedUsage() {
        assertThrows(IllegalArgumentException.class, () -> CommandAliases.alias("a", "[x] <y>", "say <x> <y>", null));
        assertThrows(IllegalArgumentException.class, () -> CommandAliases.alias("a", "<x...> <y>", "say <x> <y>", null));
        assertThrows(IllegalArgumentException.class, () -> CommandAliases.alias("a", "<x> <x>", "say <x>", null));
        assertThrows(IllegalArgumentException.class, () -> CommandAliases.alias("a", "{x}", "say", null));
        assertThrows(IllegalArgumentException.class, () -> CommandAliases.alias("a", null, " ", null));
        assertThrows(IllegalArgumentException.class, () -> CommandAliases.alias("Dev Mail", null, "say", null));
        var unused = assertThrows(IllegalArgumentException.class,
                () -> CommandAliases.alias("devmail", "<message...>", "mail send tkkr", null));
        assertEquals("command-aliases.devmail usage declares <message>, which its command never uses",
                unused.getMessage());
    }

    @Test
    void rejectsMoonbaseNamesAndAliasesThatRunAliases() {
        var mail = CommandAliases.alias("mail", null, "msg tkkr", null);
        assertThrows(IllegalArgumentException.class, () -> new CommandAliases(List.of(mail), Set.of()));
        var channel = CommandAliases.alias("staff", null, "say", null);
        assertThrows(IllegalArgumentException.class, () -> new CommandAliases(List.of(channel), Set.of("staff")));

        var first = CommandAliases.alias("first", null, "/moonbase:second", null);
        var second = CommandAliases.alias("second", null, "say hi", null);
        var loop = assertThrows(IllegalArgumentException.class,
                () -> new CommandAliases(List.of(first, second), Set.of()));
        assertEquals("command-aliases.first runs /second, which is also an alias. Aliases cannot run other aliases",
                loop.getMessage());
        var self = CommandAliases.alias("again", null, "again", null);
        assertThrows(IllegalArgumentException.class, () -> new CommandAliases(List.of(self), Set.of()));
    }

    @Test
    void standalonePropertiesRoundTrip() throws Exception {
        Properties values = new Properties();
        values.setProperty("prefix", "");
        values.setProperty("utilities-enabled", "true");
        values.setProperty("command-alias.devmail", "mail send tkkr <message>");
        values.setProperty("command-alias.devmail.usage", "<message...>");
        values.setProperty("command-alias.devmail.permission", "group.dev");
        values.setProperty("command-alias.hub", "server lobby");
        var bytes = new java.io.ByteArrayOutputStream();
        values.store(bytes, null);

        BackendSettings settings = BackendSettings.decode(bytes.toByteArray());
        var devmail = settings.aliases().get("devmail").orElseThrow();
        assertEquals("group.dev", devmail.permission());
        assertEquals("/devmail <message...>", devmail.usage());
        assertNull(settings.aliases().get("hub").orElseThrow().parameters());
        assertEquals(settings.aliases(), BackendSettings.decode(settings.encode()).aliases());

        values.setProperty("command-alias.ghost.usage", "<x>");
        var orphan = new java.io.ByteArrayOutputStream();
        values.store(orphan, null);
        assertThrows(java.io.IOException.class, () -> BackendSettings.decode(orphan.toByteArray()));
    }

    @Test
    void runTellsThePlayerTheUsageOrDispatchesTheCommand() throws Exception {
        Properties values = new Properties();
        values.setProperty("prefix", "P ");
        values.setProperty("utilities-enabled", "true");
        values.setProperty("command-alias.devmail", "mail send tkkr <message>");
        values.setProperty("command-alias.devmail.usage", "<message...>");
        var bytes = new java.io.ByteArrayOutputStream();
        values.store(bytes, null);
        BackendSettings settings = BackendSettings.decode(bytes.toByteArray());
        var messages = new java.util.ArrayList<String>();
        var dispatched = new java.util.ArrayList<String>();
        @SuppressWarnings("unchecked")
        UtilityCommands.Platform<String> platform = (UtilityCommands.Platform<String>) java.lang.reflect.Proxy
                .newProxyInstance(getClass().getClassLoader(), new Class<?>[]{UtilityCommands.Platform.class},
                        (proxy, method, arguments) -> {
                            if (method.getName().equals("message")) {
                                @SuppressWarnings("unchecked")
                                var placeholders = (Map<String, String>) arguments[3];
                                messages.add(arguments[1] + "|" + placeholders.get("usage") + "|"
                                        + placeholders.get("suggestion"));
                            }
                            return method.getName().equals("allowed") ? true : null;
                        });

        CommandAliases.run(platform, settings, "Steve", "devmail", "", dispatched::add);
        CommandAliases.run(platform, settings, "Steve", "devmail", "hello there", dispatched::add);
        CommandAliases.run(platform, settings, "Steve", "devmail", "x".repeat(300), dispatched::add);

        assertEquals(List.of("mail send tkkr hello there"), dispatched);
        assertEquals("P |/devmail <message...>|/devmail ", messages.getFirst());
        assertEquals(2, messages.size());
        assertTrue(CommandAliases.NONE.isEmpty());
    }
}
