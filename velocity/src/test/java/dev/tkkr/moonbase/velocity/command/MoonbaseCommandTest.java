package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.permission.Tristate;
import dev.tkkr.moonbase.velocity.ResponseTestFixtures;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.config.ConfigLoader;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class MoonbaseCommandTest {
    @TempDir
    Path directory;

    @Test
    void delegatesOnlyFullSubcommandNames() {
        AtomicReference<String[]> received = new AtomicReference<>();
        SimpleCommand channel = invocation -> received.set(invocation.arguments());
        MoonbaseCommand root = new MoonbaseCommand(List.of(
                child("channel", "moonbase.command.channel", channel)),
                "0.8.1",
                ResponseTestFixtures.responses());
        CommandSource source = sourceWith("moonbase.command.channel");

        root.execute(invocation(source, "moonbase", "channel", "g"));
        assertArrayEquals(new String[]{"g"}, received.get());

        received.set(null);
        root.execute(invocation(source, "moonbase", "ch", "g"));
        assertNull(received.get());
    }

    @Test
    void suggestionsArePermissionAwareAndDelegateArguments() {
        AtomicReference<String[]> received = new AtomicReference<>();
        SimpleCommand channel = new SimpleCommand() {
            @Override
            public void execute(Invocation invocation) {
            }

            @Override
            public List<String> suggest(Invocation invocation) {
                received.set(invocation.arguments());
                return List.of("global");
            }
        };
        MoonbaseCommand root = new MoonbaseCommand(List.of(
                child("channel", "moonbase.command.channel", channel),
                child("reload", "moonbase.command.reload", invocation -> {
                })), "0.8.1", ResponseTestFixtures.responses());
        CommandSource source = sourceWith("moonbase.command.channel");

        assertEquals(List.of("channel", "help"),
                root.suggest(invocation(source, "moonbase")));
        assertEquals(List.of("channel"),
                root.suggest(invocation(source, "moonbase", "help", "c")));
        assertEquals(List.of(),
                root.suggest(invocation(source, "moonbase", "help", "r")));
        assertEquals(List.of("global"), root.suggest(
                invocation(source, "moonbase", "channel", "g")));
        assertArrayEquals(new String[]{"g"}, received.get());
    }

    @Test
    void discordIsDiscoverableInHelpButCannotRunAsAMoonbaseSubcommand() throws Exception {
        var messages = new ArrayList<Component>();
        var source = capturingSource(messages, "moonbase.command.discord");
        var root = new MoonbaseCommand(List.of(), "1.0", responses(),
                dev.tkkr.moonbase.utility.CommandRestrictions.NONE, true);

        assertEquals(List.of(), root.suggest(invocation(source, "moonbase", "disc")));
        assertEquals(List.of("discord"), root.suggest(invocation(source, "moonbase", "help", "disc")));
        assertEquals(List.of(), root.suggest(invocation(sourceWith(), "moonbase", "help", "disc")));
        root.execute(invocation(source, "moonbase", "discord", "link"));
        assertEquals("Moonbase » Invalid command.", plain(messages).getFirst());
        messages.clear();
        root.execute(invocation(source, "moonbase", "help", "discord"));
        assertEquals("Moonbase » /discord", plain(messages).getFirst());
        assertEquals("Moonbase » Usage: /discord [link|unlink|notifications <on|off>]", plain(messages).get(2));
    }

    @Test
    void rootShowsOnlyVersionAndHelpPrompt() throws Exception {
        ArrayList<Component> messages = new ArrayList<>();
        MoonbaseCommand root = new MoonbaseCommand(List.of(
                child("channel", "moonbase.command.channel", invocation -> {
                })), "0.8.1", responses());

        root.execute(invocation(capturingSource(messages, "moonbase.command.channel"), "moonbase"));

        assertEquals(List.of(
                "Moonbase » Running Moonbase v0.8.1 by tkkr",
                "Moonbase » Use /moonbase help to view available commands."), plain(messages));
    }

    @Test
    void helpListsAndDescribesOnlyPermittedCommands() throws Exception {
        ArrayList<Component> messages = new ArrayList<>();
        MoonbaseCommand root = new MoonbaseCommand(List.of(
                child("channel", "moonbase.command.channel", invocation -> {
                }, "/moonbase channel [channel] [player]", "Choose an active channel.", "channel", "ch"),
                child("reload", "moonbase.command.reload", invocation -> {
                }, "/moonbase reload", "Reload the configuration.")),
                "0.8.1", responses());
        CommandSource source = capturingSource(messages, "moonbase.command.channel");

        root.execute(invocation(source, "moonbase", "help"));

        assertEquals(List.of(
                "Moonbase » Running Moonbase v0.8.1 by tkkr",
                "Moonbase » /moonbase channel [channel] [player]",
                "Moonbase » /moonbase help [command]"), plain(messages));

        messages.clear();
        root.execute(invocation(source, "moonbase", "help", "ch"));

        assertEquals(List.of(
                "Moonbase » /moonbase channel",
                "Moonbase » Choose an active channel.",
                "Moonbase » Usage: /moonbase channel [channel] [player]",
                "Moonbase » Standalone commands: /channel, /ch",
                "Moonbase » Permission: moonbase.command.channel"), plain(messages));

        messages.clear();
        root.execute(invocation(source, "moonbase", "help", "reload"));
        assertEquals(List.of(
                        "Moonbase » Unknown command, or you do not have permission to use it."),
                plain(messages));
    }

    @Test
    void helpSaysSoWhenNoCommandIsPermitted() throws Exception {
        ArrayList<Component> messages = new ArrayList<>();
        MoonbaseCommand root = new MoonbaseCommand(List.of(
                child("reload", "moonbase.command.reload", invocation -> {
                }, "/moonbase reload", "Reload the configuration.")),
                "0.8.1", responses());

        root.execute(invocation(capturingSource(messages), "moonbase", "help"));

        assertEquals(List.of(
                "Moonbase » Running Moonbase v0.8.1 by tkkr",
                "Moonbase » You do not have permission to use any Moonbase commands."), plain(messages));
    }

    private ResponseService responses() throws Exception {
        AppConfig config = new ConfigLoader().load(directory);
        return new ResponseService(config.formats.responsePrefix, config.messages);
    }

    private static MoonbaseCommand.Child child(
            String name,
            String permission,
            SimpleCommand command
    ) {
        return child(name, permission, command, "/moonbase " + name,
                "Help for " + name + ".");
    }

    private static MoonbaseCommand.Child child(
            String name,
            String permission,
            SimpleCommand command,
            String usage,
            String description,
            String... aliases
    ) {
        return new MoonbaseCommand.Child(name, permission, command,
                new MoonbaseCommand.Help(usage, description, List.of(aliases)));
    }

    private static CommandSource sourceWith(String... permissions) {
        Set<String> allowed = Set.of(permissions);
        return permission -> allowed.contains(permission) ? Tristate.TRUE : Tristate.FALSE;
    }

    private static CommandSource capturingSource(
            List<Component> messages,
            String... permissions
    ) {
        Set<String> allowed = Set.of(permissions);
        return (CommandSource) Proxy.newProxyInstance(
                CommandSource.class.getClassLoader(),
                new Class<?>[]{CommandSource.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "getPermissionValue" -> allowed.contains(arguments[0])
                            ? Tristate.TRUE : Tristate.FALSE;
                    case "hasPermission" -> allowed.contains(arguments[0]);
                    case "sendMessage" -> {
                        if (arguments != null) {
                            for (Object argument : arguments) {
                                if (argument instanceof Component component) {
                                    messages.add(component);
                                }
                            }
                        }
                        yield null;
                    }
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static List<String> plain(List<Component> messages) {
        PlainTextComponentSerializer serializer = PlainTextComponentSerializer.plainText();
        return messages.stream().map(serializer::serialize).toList();
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return '\0';
        }
        return 0;
    }

    private static SimpleCommand.Invocation invocation(
            CommandSource source,
            String alias,
            String... arguments
    ) {
        return new SimpleCommand.Invocation() {
            @Override
            public CommandSource source() {
                return source;
            }

            @Override
            public String[] arguments() {
                return arguments;
            }

            @Override
            public String alias() {
                return alias;
            }
        };
    }
}
