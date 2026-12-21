package dev.tkkr.moonbase.velocity.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import dev.tkkr.moonbase.utility.ChatTokens;
import dev.tkkr.moonbase.utility.CommandSyntax;
import dev.tkkr.moonbase.utility.CommandTree;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Registers a {@link SimpleCommand} as a Brigadier command whose arguments carry the names from {@link CommandSyntax},
 * so clients show {@code <player>} instead of Velocity's generic {@code <arguments>}. The command keeps its own
 * permission check, execution, and suggestions. Velocity can send only Brigadier's own argument types, so a slot that
 * may hold more than a plain word ends the chain and reads the rest of the line.
 */
public final class SyntaxCommands {
    static final CommandTree.Arguments<CommandSource> ARGUMENTS = new CommandTree.Arguments<>() {
        @Override
        public ArgumentType<?> word(CommandSyntax.Slot slot) {
            return slot.plainWord() ? StringArgumentType.word() : null;
        }

        @Override
        public ArgumentType<?> greedy() {
            return StringArgumentType.greedyString();
        }

        @Override
        public SuggestionProvider<CommandSource> suggestions(
                BiFunction<CommandSource, SuggestionsBuilder, CompletableFuture<Suggestions>> provider) {
            return (context, builder) -> provider.apply(context.getSource(), builder);
        }
    };

    record Call(CommandSource source, String alias, String[] arguments) implements SimpleCommand.Invocation {
    }

    private SyntaxCommands() {
    }

    /**
     * Registers {@code command} under {@code label} alone, with the argument names {@link CommandSyntax} gives
     * {@code syntax}, and returns its metadata for unregistering.
     */
    public static CommandMeta register(CommandManager manager, Object plugin, String label, String syntax,
                                       SimpleCommand command) {
        BrigadierCommand brigadier = brigadier(label, syntax, command);
        CommandMeta meta = manager.metaBuilder(brigadier).plugin(plugin).build();
        manager.register(meta, brigadier);
        return meta;
    }

    static BrigadierCommand brigadier(String label, String syntax, SimpleCommand command) {
        return brigadier(label, syntax, command, null);
    }

    /**
     * Builds {@code command} under {@code label}. {@code text}, when not null, adds candidates for the word being typed
     * in a free-text argument such as a chat message, after the command's own suggestions.
     */
    static BrigadierCommand brigadier(String label, String syntax, SimpleCommand command,
                                      BiFunction<CommandSource, String, List<String>> text) {
        LiteralArgumentBuilder<CommandSource> literal = root(label, command);
        CommandTree.attach(literal, syntax, ARGUMENTS, null,
                values(label, command, text, typed -> CommandSyntax.slot(syntax, typed)), executor(label, command));
        return new BrigadierCommand(literal);
    }

    /**
     * Builds {@code command} under {@code label} with a literal for each of {@code subcommands}, followed by the
     * arguments of the syntax it maps to. {@code requirement} decides who sees each subcommand.
     */
    static BrigadierCommand brigadier(String label, Map<String, String> subcommands,
                                      Function<String, Predicate<CommandSource>> requirement, SimpleCommand command,
                                      BiFunction<CommandSource, String, List<String>> text) {
        LiteralArgumentBuilder<CommandSource> literal = root(label, command);
        CommandTree.attachSubcommands(literal, subcommands, ARGUMENTS, requirement,
                values(label, command, text, typed -> {
                    String syntax = typed.isEmpty() ? null : subcommands.get(typed.getFirst());
                    return syntax == null ? null : CommandSyntax.slot(syntax, typed.subList(1, typed.size()));
                }), executor(label, command), (name, branch) ->
                        name.equals("settings") && command instanceof MoonbaseCommand root
                                ? source -> root.offersSetting(source, branch) : null);
        return new BrigadierCommand(literal);
    }

    private static LiteralArgumentBuilder<CommandSource> root(String label, SimpleCommand command) {
        return BrigadierCommand.literalArgumentBuilder(label)
                .requires(source -> command.hasPermission(new Call(source, label, new String[0])))
                .executes(context -> {
                    command.execute(new Call(context.getSource(), label, new String[0]));
                    return Command.SINGLE_SUCCESS;
                });
    }

    private static CommandTree.Executor<CommandSource> executor(String label, SimpleCommand command) {
        return (context, args) -> {
            command.execute(new Call(context.getSource(), label, args));
            return Command.SINGLE_SUCCESS;
        };
    }

    /**
     * Asks {@code command} for suggestions, then adds the fixed choices of a choice slot and, for a free-text slot,
     * the candidates from {@code text}. {@code slots} describes the argument after the words typed.
     */
    private static CommandTree.Values<CommandSource> values(String label, SimpleCommand command,
                                                            BiFunction<CommandSource, String, List<String>> text,
                                                            Function<List<String>, CommandSyntax.Slot> slots) {
        return new CommandTree.Values<>() {
            @Override
            public List<String> values(CommandSource source, List<String> typed, String partial) {
                return valuesAsync(source, typed, partial).join();
            }

            @Override
            public CompletableFuture<List<String>> valuesAsync(CommandSource source, List<String> typed,
                                                               String partial) {
                List<String> arguments = new ArrayList<>(typed);
                arguments.add(partial);
                CompletableFuture<List<String>> own = command.suggestAsync(
                        new Call(source, label, arguments.toArray(String[]::new)));
                CommandSyntax.Slot slot = slots.apply(typed);
                if (slot == null) {
                    return own;
                }
                List<String> extra = new ArrayList<>();
                if (slot.kind() == CommandSyntax.Kind.CHOICE) {
                    extra.addAll(slot.choices());
                } else if (slot.kind() == CommandSyntax.Kind.TEXT) {
                    if (slot.chat()) extra.addAll(ChatTokens.suggestions(partial));
                    if (text != null) extra.addAll(text.apply(source, partial));
                }
                if (extra.isEmpty()) {
                    return own;
                }
                return own.thenApply(values -> {
                    List<String> combined = new ArrayList<>(values);
                    combined.addAll(extra);
                    return combined;
                });
            }
        };
    }
}
