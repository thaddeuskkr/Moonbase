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
import dev.tkkr.moonbase.utility.CommandSyntax;
import dev.tkkr.moonbase.utility.CommandTree;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

/**
 * Registers a {@link SimpleCommand} as a Brigadier command whose arguments carry the names from {@link CommandSyntax},
 * so clients show {@code <player>} instead of Velocity's generic {@code <arguments>}. The command keeps its own
 * permission check, execution, and suggestions. Velocity can send only Brigadier's own argument types, so a slot that
 * may hold more than a plain word ends the chain and reads the rest of the line.
 */
public final class SyntaxCommands {
    private static final CommandTree.Arguments<CommandSource> ARGUMENTS = new CommandTree.Arguments<>() {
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

    private record Call(CommandSource source, String alias, String[] arguments) implements SimpleCommand.Invocation {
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
        LiteralArgumentBuilder<CommandSource> literal = BrigadierCommand.literalArgumentBuilder(label)
                .requires(source -> command.hasPermission(new Call(source, label, new String[0])))
                .executes(context -> {
                    command.execute(new Call(context.getSource(), label, new String[0]));
                    return Command.SINGLE_SUCCESS;
                });
        CommandTree.attach(literal, syntax, ARGUMENTS, null, (source, typed, partial) -> {
            List<String> arguments = new ArrayList<>(typed);
            arguments.add(partial);
            return command.suggest(new Call(source, label, arguments.toArray(String[]::new)));
        }, (context, args) -> {
            command.execute(new Call(context.getSource(), label, args));
            return Command.SINGLE_SUCCESS;
        });
        return new BrigadierCommand(literal);
    }
}
