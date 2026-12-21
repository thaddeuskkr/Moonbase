package dev.tkkr.moonbase.utility;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;

class CommandTreeTest {
    private final CommandDispatcher<String> dispatcher = new CommandDispatcher<>();
    private final CommandTree.Arguments<String> arguments = new CommandTree.Arguments<>() {
        public StringArgumentType word(CommandSyntax.Slot slot) { return StringArgumentType.word(); }
        public StringArgumentType greedy() { return StringArgumentType.greedyString(); }
        public SuggestionProvider<String> suggestions(
                BiFunction<String, SuggestionsBuilder, CompletableFuture<Suggestions>> provider) {
            return (context, builder) -> provider.apply(context.getSource(), builder);
        }
    };

    @Test
    void everyBuiltInArgumentHasUsageAndCompletesTheRightWord() throws Exception {
        var names = new java.util.HashSet<>(CommandAliases.RESERVED);
        names.add("discord");
        for (String name : names) {
            for (String label : List.of(name, "moonbase:" + name)) {
                var root = LiteralArgumentBuilder.<String>literal(label).executes(context -> 1);
                CommandTree.attach(root, name, arguments, null, (input, typed, partial) -> {
                    var words = List.of(input.split(" "));
                    assertEquals(words.subList(1, words.size() - 1), typed, input);
                    assertEquals("prob", partial, input);
                    return List.of("probe");
                }, (context, args) -> {
                    assertEquals(context.getInput(), label + " " + String.join(" ", args));
                    return 1;
                });
                check(dispatcher.register(root), label, name);
            }
        }
    }

    @Test
    void customAliasesCompleteVisiblePlayersAndChatWithoutExposingTemplateValues() throws Exception {
        var alias = CommandAliases.alias("sendnote", "<recipient> <body...>", "msg <recipient> <body>", null);
        var root = LiteralArgumentBuilder.<String>literal("sendnote");
        CommandAliases.attach(root, alias, arguments, context -> {
            assertEquals("Alex hello  again", CommandTree.rest(context));
            return 1;
        }, (source, prefix) -> List.of("Alex"));
        dispatcher.register(root);
        assertEquals(1, dispatcher.execute("sendnote Alex hello  again", "sender"));
        for (String input : List.of("sendnote Al", "sendnote Alex hello :sku")) {
            var results = dispatcher.getCompletionSuggestions(dispatcher.parse(input, "sender")).join();
            assertEquals(List.of(input.endsWith("Al") ? "sendnote Alex" : "sendnote Alex hello :skull:"),
                    results.getList().stream().map(s -> s.apply(input)).toList());
        }
        var login = CommandAliases.alias("enter", "[code=secret]", "group join Crew <code>", null);
        root = LiteralArgumentBuilder.<String>literal("enter");
        CommandAliases.attach(root, login, arguments, context -> 1, (source, prefix) -> List.of("Alex"));
        dispatcher.register(root);
        assertTrue(dispatcher.getCompletionSuggestions(dispatcher.parse("enter ", "sender")).join().isEmpty());
    }

    private void check(CommandNode<String> node, String path, String syntax) throws Exception {
        var usage = dispatcher.getSmartUsage(node, path);
        for (var child : node.getChildren()) {
            if (!(child instanceof ArgumentCommandNode<String, ?> argument)) {
                check(child, path + " " + child.getName(), syntax);
                continue;
            }
            String input = path + " prob";
            assertNotNull(argument.getCustomSuggestions(), input);
            assertNotEquals("args", child.getName(), input);
            assertTrue(usage.get(child).contains("<" + child.getName() + ">"), input);
            var words = List.of(path.split(" "));
            var slot = CommandSyntax.slot(syntax, words.subList(1, words.size()));
            assertNotNull(slot, path);
            var result = dispatcher.getCompletionSuggestions(dispatcher.parse(input, input)).join();
            assertTrue(result.getList().stream().anyMatch(s -> s.apply(input).equals(path + " probe")), input);
            String next = path + " " + switch (child.getName()) {
                case "walk|fly|speed" -> "walk";
                case "show|reset|set|give", "set|value" -> "set";
                case "player|x" -> "1";
                default -> "sample";
            };
            assertEquals(1, dispatcher.execute(next, next), next);
            check(child, next, syntax);
        }
    }
}
