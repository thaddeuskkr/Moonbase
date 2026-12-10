package dev.tkkr.moonbase.velocity.command;

import com.mojang.brigadier.CommandDispatcher;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class SyntaxCommandsTest {
    private final List<String> calls = new ArrayList<>();
    private final SimpleCommand command = new SimpleCommand() {
        @Override
        public void execute(Invocation invocation) {
            calls.add(invocation.alias() + " " + List.of(invocation.arguments()));
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            calls.add("suggest " + List.of(invocation.arguments()));
            return List.of("Alice", "Bob");
        }
    };

    @Test
    void namesArgumentsAndPassesThemToTheCommand() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSource>();
        dispatcher.getRoot().addChild(SyntaxCommands.brigadier("msg", "msg", command).getNode());
        CommandSource source = source();

        assertNotNull(dispatcher.getRoot().getChild("msg").getChild("player").getChild("message"));
        dispatcher.execute("msg Bob hello  there", source);
        dispatcher.execute("msg", source);
        var suggestions = dispatcher.getCompletionSuggestions(dispatcher.parse("msg b", source)).join();

        assertEquals(List.of("msg [Bob, hello, there]", "msg []", "suggest [b]"), calls);
        assertEquals(List.of("Bob"), suggestions.getList().stream().map(suggestion -> suggestion.getText()).toList());
    }

    @Test
    void endsTheChainWhereAPlainWordCannotHoldTheArgument() {
        var tp = SyntaxCommands.brigadier("tp", "tp", command).getNode();

        assertNotNull(tp.getChild("player|x"));
        assertNull(tp.getChild("player|x").getChild("player|y"));
    }

    private static CommandSource source() {
        return (CommandSource) Proxy.newProxyInstance(CommandSource.class.getClassLoader(),
                new Class<?>[]{CommandSource.class}, (ignored, method, args) -> switch (method.getName()) {
                    case "hasPermission" -> true;
                    case "getPermissionValue" -> com.velocitypowered.api.permission.Tristate.TRUE;
                    default -> null;
                });
    }
}
