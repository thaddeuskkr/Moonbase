package dev.tkkr.moonbase.utility;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Predicate;

/**
 * Builds the named Brigadier argument nodes for a command from {@link CommandSyntax}, for any platform's command
 * source type. Every slot but the last reads one word; the last reads the rest of the line, so the command still
 * receives and validates any extra arguments. A platform that cannot read a slot as one word ends the chain there with
 * a rest-of-line node. Every node asks the server for suggestions.
 */
public final class CommandTree {
    /** A platform's argument types and suggestion wrapper. */
    public interface Arguments<S> {
        /** Returns the type that reads {@code slot} as one word, or null when this platform has none for it. */
        ArgumentType<?> word(CommandSyntax.Slot slot);

        /** Returns the type that reads the rest of the line. */
        ArgumentType<?> greedy();

        /** Wraps a suggestion function in the provider form this platform sends to clients. */
        SuggestionProvider<S> suggestions(BiFunction<S, SuggestionsBuilder, CompletableFuture<Suggestions>> provider);
    }

    @FunctionalInterface
    public interface Values<S> {
        /**
         * Returns candidates for the argument after {@code typed}. {@code partial} is the unfinished argument; the
         * caller keeps only candidates that match it.
         */
        List<String> values(S source, List<String> typed, String partial);
    }

    @FunctionalInterface
    public interface Executor<S> {
        int run(CommandContext<S> context, String[] args);
    }

    private CommandTree() {
    }

    /**
     * Adds the argument chain for {@code syntax}, an alias {@link CommandSyntax} knows, under {@code parent}.
     * {@code requirement}, when not null, guards the first argument node. Adds nothing for a command without
     * arguments.
     */
    public static <S> void attach(ArgumentBuilder<S, ?> parent, String syntax, Arguments<S> arguments,
                                  Predicate<S> requirement, Values<S> values, Executor<S> executor) {
        List<CommandSyntax.Slot> slots = CommandSyntax.slots(syntax);
        int end = 0;
        while (end < slots.size() - 1 && arguments.word(slots.get(end)) != null) {
            end++;
        }
        RequiredArgumentBuilder<S, ?> next = null;
        for (int index = Math.min(end, slots.size() - 1); index >= 0; index--) {
            int depth = index;
            ArgumentType<?> type = index == end ? arguments.greedy() : arguments.word(slots.get(index));
            RequiredArgumentBuilder<S, ?> node = RequiredArgumentBuilder.<S, Object>argument(slots.get(index).name(),
                            cast(type))
                    .suggests(arguments.suggestions((source, builder) -> suggest(source, builder, depth, values)))
                    .executes(context -> executor.run(context, arguments(context)));
            if (next != null) {
                node.then(next);
            }
            next = node;
        }
        if (next != null) {
            if (requirement != null) {
                next.requires(requirement);
            }
            parent.then(next);
        }
    }

    @SuppressWarnings("unchecked")
    private static ArgumentType<Object> cast(ArgumentType<?> type) {
        return (ArgumentType<Object>) type;
    }

    /** Returns the name of the command literal that was run, the last literal among the parsed nodes. */
    public static <S> String label(CommandContext<S> context) {
        int literal = literal(context.getNodes());
        return literal < 0 ? "" : context.getNodes().get(literal).getNode().getName();
    }

    /** Returns the words typed after the command literal, the last literal among the parsed nodes. */
    public static <S> String[] arguments(CommandContext<S> context) {
        List<ParsedCommandNode<S>> nodes = context.getNodes();
        int literal = literal(nodes);
        if (literal < 0 || literal == nodes.size() - 1) {
            return new String[0];
        }
        String typed = context.getInput().substring(nodes.get(literal).getRange().getEnd(),
                nodes.getLast().getRange().getEnd()).strip();
        return typed.isEmpty() ? new String[0] : typed.split("\\s+");
    }

    /** Returns everything typed after the command literal, spacing kept, without surrounding whitespace. */
    public static <S> String rest(CommandContext<S> context) {
        List<ParsedCommandNode<S>> nodes = context.getNodes();
        int literal = literal(nodes);
        return literal < 0 ? "" : context.getInput().substring(nodes.get(literal).getRange().getEnd()).strip();
    }

    private static <S> int literal(List<ParsedCommandNode<S>> nodes) {
        int index = nodes.size() - 1;
        while (index >= 0 && !(nodes.get(index).getNode() instanceof LiteralCommandNode)) {
            index--;
        }
        return index;
    }

    private static <S> CompletableFuture<Suggestions> suggest(S source, SuggestionsBuilder builder, int depth,
                                                              Values<S> values) {
        String input = builder.getInput();
        List<String> typed = new ArrayList<>();
        String before = input.substring(0, builder.getStart()).strip();
        if (depth > 0 && !before.isEmpty()) {
            String[] words = before.split("\\s+");
            typed.addAll(Arrays.asList(words).subList(Math.max(0, words.length - depth), words.length));
        }
        String[] remaining = builder.getRemaining().split(" ", -1);
        for (int index = 0; index < remaining.length - 1; index++) {
            if (!remaining[index].isEmpty()) {
                typed.add(remaining[index]);
            }
        }
        String partial = remaining[remaining.length - 1];
        SuggestionsBuilder offset = builder.createOffset(input.length() - partial.length());
        String lower = partial.toLowerCase(Locale.ROOT);
        List<String> candidates = values.values(source, List.copyOf(typed), partial);
        if (candidates != null) {
            candidates.stream().distinct().filter(value -> matches(value.toLowerCase(Locale.ROOT), lower))
                    .forEach(offset::suggest);
        }
        return offset.buildFuture();
    }

    /** Matches by prefix, and also by the path of a namespaced ID, so {@code dia} offers {@code minecraft:diamond}. */
    static boolean matches(String value, String partial) {
        if (value.startsWith(partial)) {
            return true;
        }
        int colon = value.indexOf(':');
        return colon >= 0 && partial.indexOf(':') < 0 && value.startsWith(partial, colon + 1);
    }
}
