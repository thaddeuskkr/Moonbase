package dev.tkkr.apolune.velocity.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.permission.Tristate;
import dev.tkkr.apolune.velocity.ResponseTestFixtures;
import dev.tkkr.apolune.velocity.config.AppConfig;
import dev.tkkr.apolune.velocity.config.ConfigLoader;
import dev.tkkr.apolune.velocity.service.ResponseService;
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

class ApoluneCommandTest {
    @TempDir
    Path directory;

    @Test
    void delegatesOnlyFullSubcommandNames() {
        AtomicReference<String[]> received = new AtomicReference<>();
        SimpleCommand channel = invocation -> received.set(invocation.arguments());
        ApoluneCommand root = new ApoluneCommand(List.of(
                child("channel", "apolune.command.channel", channel)),
                "0.8.1",
                ResponseTestFixtures.responses());
        CommandSource source = sourceWith("apolune.command.channel");

        root.execute(invocation(source, "apolune", "channel", "g"));
        assertArrayEquals(new String[]{"g"}, received.get());

        received.set(null);
        root.execute(invocation(source, "apolune", "ch", "g"));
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
        ApoluneCommand root = new ApoluneCommand(List.of(
                child("channel", "apolune.command.channel", channel),
                child("reload", "apolune.command.reload", invocation -> {
                })), "0.8.1", ResponseTestFixtures.responses());
        CommandSource source = sourceWith("apolune.command.channel");

        assertEquals(List.of("channel", "help"),
                root.suggest(invocation(source, "apolune")));
        assertEquals(List.of("channel"),
                root.suggest(invocation(source, "apolune", "help", "c")));
        assertEquals(List.of(),
                root.suggest(invocation(source, "apolune", "help", "r")));
        assertEquals(List.of("global"), root.suggest(
                invocation(source, "apolune", "channel", "g")));
        assertArrayEquals(new String[]{"g"}, received.get());
    }

    @Test
    void rootShowsOnlyVersionAndHelpPrompt() throws Exception {
        ArrayList<Component> messages = new ArrayList<>();
        ApoluneCommand root = new ApoluneCommand(List.of(
                child("channel", "apolune.command.channel", invocation -> {
                })), "0.8.1", responses());

        root.execute(invocation(capturingSource(messages, "apolune.command.channel"), "apolune"));

        assertEquals(List.of(
                "Apolune » Running Apolune v0.8.1 by thaddeuskkr",
                "Apolune » Use /apolune help to view available commands."), plain(messages));
    }

    @Test
    void helpListsAndDescribesOnlyPermittedCommands() throws Exception {
        ArrayList<Component> messages = new ArrayList<>();
        ApoluneCommand root = new ApoluneCommand(List.of(
                child("channel", "apolune.command.channel", invocation -> {
                }, "/apolune channel [channel] [player]", "Choose an active channel.", "channel", "ch"),
                child("reload", "apolune.command.reload", invocation -> {
                }, "/apolune reload", "Reload the configuration.")),
                "0.8.1", responses());
        CommandSource source = capturingSource(messages, "apolune.command.channel");

        root.execute(invocation(source, "apolune", "help"));

        assertEquals(List.of(
                "Apolune » Running Apolune v0.8.1 by thaddeuskkr",
                "Apolune » /apolune channel [channel] [player]",
                "Apolune » /apolune help [command]"), plain(messages));

        messages.clear();
        root.execute(invocation(source, "apolune", "help", "ch"));

        assertEquals(List.of(
                "Apolune » /apolune channel",
                "Apolune » Choose an active channel.",
                "Apolune » Usage: /apolune channel [channel] [player]",
                "Apolune » Standalone commands: /channel, /ch",
                "Apolune » Permission: apolune.command.channel"), plain(messages));

        messages.clear();
        root.execute(invocation(source, "apolune", "help", "reload"));
        assertEquals(List.of(
                        "Apolune » Unknown command, or you do not have permission to use it."),
                plain(messages));
    }

    private ResponseService responses() throws Exception {
        AppConfig config = new ConfigLoader().load(directory);
        return new ResponseService(config.formats.responsePrefix, config.messages);
    }

    private static ApoluneCommand.Child child(
            String name,
            String permission,
            SimpleCommand command
    ) {
        return child(name, permission, command, "/apolune " + name,
                "Help for " + name + ".");
    }

    private static ApoluneCommand.Child child(
            String name,
            String permission,
            SimpleCommand command,
            String usage,
            String description,
            String... aliases
    ) {
        return new ApoluneCommand.Child(name, permission, command,
                new ApoluneCommand.Help(usage, description, List.of(aliases)));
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
