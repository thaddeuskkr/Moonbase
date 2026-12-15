package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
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
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerBroadcastCommandTest {
    private static final List<String> SERVERS = List.of("Lobby", "survival", "creative");

    @TempDir
    Path directory;

    private record Published(List<String> servers, String content) {
    }

    @Test
    void resolvesServerNamesDeduplicatesAndPublishesTheRest() throws Exception {
        List<Published> published = new ArrayList<>();
        ArrayList<Component> replies = new ArrayList<>();

        command(published).execute(invocation(source(replies), "lobby,survival,LOBBY,", "Restart", "in", "5"));

        assertEquals(List.of(new Published(List.of("Lobby", "survival"), "Restart in 5")), published);
        assertTrue(replies.isEmpty());
    }

    @Test
    void refusesUnknownServersAndMissingMessages() throws Exception {
        List<Published> published = new ArrayList<>();
        ArrayList<Component> replies = new ArrayList<>();
        ServerBroadcastCommand command = command(published);

        command.execute(invocation(source(replies), "lobby,nether", "hi"));
        command.execute(invocation(source(replies), "lobby"));
        command.execute(invocation(source(replies), ",", "hi"));

        assertTrue(published.isEmpty());
        PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();
        assertTrue(plain.serialize(replies.get(0)).contains("nether"));
        assertTrue(plain.serialize(replies.get(1)).contains("/serverbroadcast"));
        assertTrue(plain.serialize(replies.get(2)).contains("/serverbroadcast"));
    }

    @Test
    void suggestsServersAfterTheLastComma() throws Exception {
        ServerBroadcastCommand command = command(new ArrayList<>());
        CommandSource source = source(new ArrayList<>());

        assertEquals(SERVERS.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList(),
                command.suggest(invocation(source)));
        assertEquals(List.of("lobby,survival"), command.suggest(invocation(source, "lobby,s")));
        assertEquals(List.of("Lobby,creative", "Lobby,survival"), command.suggest(invocation(source, "Lobby,")));
        assertEquals(List.of(), command.suggest(invocation(source, "lobby", "hi")));
    }

    private ServerBroadcastCommand command(List<Published> published) throws java.io.IOException {
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService(config.formats.responsePrefix, config.messages);
        return new ServerBroadcastCommand(
                name -> SERVERS.stream().filter(server -> server.equalsIgnoreCase(name)).findFirst(),
                () -> SERVERS.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList(),
                (source, servers, content) -> {
                    published.add(new Published(servers, content));
                    return CompletableFuture.completedFuture(null);
                },
                config.chat, responses);
    }

    private static CommandSource source(List<Component> replies) {
        return (CommandSource) Proxy.newProxyInstance(
                CommandSource.class.getClassLoader(), new Class<?>[]{CommandSource.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("sendMessage") && arguments != null) {
                        for (Object argument : arguments) {
                            if (argument instanceof Component component) {
                                replies.add(component);
                            }
                        }
                    }
                    return method.getReturnType() == boolean.class ? false : null;
                });
    }

    private static SimpleCommand.Invocation invocation(CommandSource source, String... arguments) {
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
                return "serverbroadcast";
            }
        };
    }
}
