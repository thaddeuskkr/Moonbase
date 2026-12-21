package dev.tkkr.moonbase.utility;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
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
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Builds the named Brigadier argument nodes for a command from {@link CommandSyntax}, for any platform's command
 * source type. Every slot but the last reads one word; the last reads the rest of the line, so the command still
 * receives and validates any extra arguments. A platform that cannot read a slot as one word ends the chain there with
 * a rest-of-line node named after the slots it covers. Every node asks the server for suggestions.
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

        /** Returns the same candidates later, for platforms whose suggestions need storage or the network. */
        default CompletableFuture<List<String>> valuesAsync(S source, List<String> typed, String partial) {
            return CompletableFuture.completedFuture(values(source, typed, partial));
        }
    }

    @FunctionalInterface
    public interface Executor<S> {
        int run(CommandContext<S> context, String[] args) throws com.mojang.brigadier.exceptions.CommandSyntaxException;
    }

    private CommandTree() {
    }

    /**
     * Adds the argument chain for {@code syntax}, an alias {@link CommandSyntax} knows, under {@code parent}.
     * {@code requirement}, when not null, guards the first argument node, or each subcommand literal of a command with
     * {@link CommandSyntax#branches(String) branches}. Adds nothing for a command without arguments. A subcommand
     * reaches {@code executor} as the first argument, as if it had been typed as one.
     */
    public static <S> void attach(ArgumentBuilder<S, ?> parent, String syntax, Arguments<S> arguments,
                                  Predicate<S> requirement, Values<S> values, Executor<S> executor) {
        attach(parent, syntax, arguments, requirement, values, executor, ignored -> null);
    }

    private static <S> void attach(ArgumentBuilder<S, ?> parent, String syntax, Arguments<S> arguments,
                                   Predicate<S> requirement, Values<S> values, Executor<S> executor,
                                   Function<String, Predicate<S>> branchRequirement) {
        Map<String, String> subcommands = CommandSyntax.subcommands(syntax);
        if (!subcommands.isEmpty()) {
            attachSubcommands(parent, subcommands, arguments, name -> requirement, values, executor);
            return;
        }
        Map<String, List<CommandSyntax.Slot>> branches = CommandSyntax.branches(syntax);
        if (branches.isEmpty()) {
            RequiredArgumentBuilder<S, ?> chain = chain(CommandSyntax.slots(syntax), 0, arguments, values, executor);
            if (chain != null) {
                if (requirement != null) {
                    chain.requires(requirement);
                }
                parent.then(chain);
            }
            return;
        }
        branches.forEach((name, slots) -> {
            Executor<S> branch = (context, args) -> executor.run(context, prepend(name, args));
            LiteralArgumentBuilder<S> literal = LiteralArgumentBuilder.<S>literal(name)
                    .executes(context -> branch.run(context, arguments(context)));
            Predicate<S> required = requirement != null ? requirement : branchRequirement.apply(name);
            if (required != null) literal.requires(required);
            RequiredArgumentBuilder<S, ?> chain = chain(slots, 1, arguments, values, branch);
            if (chain != null) {
                literal.then(chain);
            }
            parent.then(literal);
        });
    }

    /**
     * Adds a literal under {@code parent} for each of {@code subcommands}, followed by the arguments of the syntax it
     * maps to, as {@link #attach} builds them. {@code requirement} gives each literal's requirement, or null for none.
     * The subcommand reaches {@code values} and {@code executor} as the first argument.
     */
    public static <S> void attachSubcommands(ArgumentBuilder<S, ?> parent, Map<String, String> subcommands,
                                             Arguments<S> arguments, Function<String, Predicate<S>> requirement,
                                             Values<S> values, Executor<S> executor) {
        attachSubcommands(parent, subcommands, arguments, requirement, values, executor, (command, branch) -> null);
    }

    /** Platforms wrap branch checks in their own permission type, just like command root checks. */
    public static <S> void attachSubcommands(ArgumentBuilder<S, ?> parent, Map<String, String> subcommands,
                                             Arguments<S> arguments, Function<String, Predicate<S>> requirement,
                                             Values<S> values, Executor<S> executor,
                                             BiFunction<String, String, Predicate<S>> branchRequirement) {
        subcommands.forEach((name, syntax) -> {
            Executor<S> run = (context, args) -> executor.run(context, prepend(name, args));
            LiteralArgumentBuilder<S> literal = LiteralArgumentBuilder.<S>literal(name)
                    .executes(context -> run.run(context, arguments(context)));
            Predicate<S> required = requirement.apply(name);
            if (required != null) {
                literal.requires(required);
            }
            attach(literal, syntax, arguments, null, prefixed(name, values), run,
                    branch -> branchRequirement.apply(name, branch));
            parent.then(literal);
        });
    }

    private static <S> Values<S> prefixed(String name, Values<S> values) {
        return new Values<>() {
            @Override
            public List<String> values(S source, List<String> typed, String partial) {
                return values.values(source, with(name, typed), partial);
            }

            @Override
            public CompletableFuture<List<String>> valuesAsync(S source, List<String> typed, String partial) {
                return values.valuesAsync(source, with(name, typed), partial);
            }
        };
    }

    private static List<String> with(String first, List<String> rest) {
        List<String> typed = new ArrayList<>(rest.size() + 1);
        typed.add(first);
        typed.addAll(rest);
        return List.copyOf(typed);
    }

    /**
     * Builds the argument nodes for {@code slots}, which follow {@code offset} words after the command literal, and
     * returns the first, or null when there are none.
     */
    static <S> RequiredArgumentBuilder<S, ?> chain(List<CommandSyntax.Slot> slots, int offset,
                                                          Arguments<S> arguments, Values<S> values,
                                                          Executor<S> executor) {
        if (slots.isEmpty()) return null;
        List<ArgumentType<?>> types = new ArrayList<>(slots.size());
        for (int i = 0; i < slots.size() - 1; i++) {
            var type = arguments.word(slots.get(i));
            if (type == null) break;
            types.add(type);
        }
        int end = types.size();
        types.add(arguments.greedy());
        RequiredArgumentBuilder<S, ?> next = null;
        for (int index = end; index >= 0; index--) {
            int depth = offset + index;
            int parsed = index + 1;
            RequiredArgumentBuilder<S, ?> node = RequiredArgumentBuilder.<S, Object>argument(
                            index == end ? restName(slots.subList(index, slots.size())) : slots.get(index).name(),
                            cast(types.get(index)))
                    .suggests(arguments.suggestions((source, builder) -> suggest(source, builder, depth, values)))
                    .executes(context -> executor.run(context, tail(context, parsed)));
            if (next != null) {
                node.then(next);
                // Velocity's word parser stops at punctuation such as the comma in bar,chat. Keep the
                // named argument for ordinary values and give each exceptional choice the same children.
                if (next.getType() instanceof StringArgumentType string
                        && string.getType() == StringArgumentType.StringType.SINGLE_WORD) {
                    for (String choice : slots.get(index + 1).choices()) {
                        if (choice.chars().allMatch(c -> StringReader.isAllowedInUnquotedString((char) c))) continue;
                        var literal = LiteralArgumentBuilder.<S>literal(choice).executes(next.getCommand());
                        next.getArguments().forEach(literal::then);
                        node.then(literal);
                    }
                }
            }
            next = node;
        }
        return next;
    }

    /**
     * Names a rest-of-line node after every slot it reads. Clients wrap a node's name in angle brackets, so a node that
     * ends the chain early still shows each argument, such as {@code <servers> <message>}.
     */
    private static String restName(List<CommandSyntax.Slot> slots) {
        return String.join("> <", slots.stream().map(CommandSyntax.Slot::name).toList());
    }

    private static String[] prepend(String first, String[] rest) {
        String[] args = new String[rest.length + 1];
        args[0] = first;
        System.arraycopy(rest, 0, args, 1, rest.length);
        return args;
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

    /** Count the chain's own nodes so a literal value inside it does not discard earlier arguments. */
    private static <S> String[] tail(CommandContext<S> context, int count) {
        var nodes = context.getNodes();
        return context.getInput().substring(nodes.get(nodes.size() - count).getRange().getStart(),
                nodes.getLast().getRange().getEnd()).strip().split("\\s+");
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
        return values.valuesAsync(source, List.copyOf(typed), partial).thenApply(candidates -> {
            if (candidates != null) {
                candidates.stream().filter(value -> matches(value.toLowerCase(Locale.ROOT), lower)).distinct()
                        .forEach(offset::suggest);
            }
            return offset.build();
        });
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
