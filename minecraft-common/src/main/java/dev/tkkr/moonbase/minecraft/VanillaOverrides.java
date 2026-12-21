package dev.tkkr.moonbase.minecraft;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import dev.tkkr.moonbase.utility.CommandTree;
import dev.tkkr.moonbase.utility.UtilityCommands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * Lets Moonbase take vanilla command names. Each vanilla command Moonbase can replace is copied to
 * {@code /minecraft:<name>} first. The short name then becomes a switch: players on a server whose settings override
 * that command run Moonbase's version when they type it, and every other source (console, command blocks, functions
 * even when a player runs them, or players when the override is off) runs the vanilla copy unchanged. Each side has its own argument branch, so a player sees the
 * argument names and suggestions of the version they will run.
 */
final class VanillaOverrides {
    static final List<String> CHAT = List.of("msg", "tell", "w", "me");
    static final List<String> NAMES = Stream.concat(UtilityCommands.VANILLA_OVERRIDES.stream(), Stream.of("teleport"))
            .toList();

    @FunctionalInterface
    interface Moonbase {
        int run(ServerPlayer player, String name, String[] args);
    }

    private VanillaOverrides() {
    }

    /** Adds {@code /minecraft:<name>} for each vanilla command Moonbase can replace. */
    static void namespace(CommandDispatcher<CommandSourceStack> dispatcher, boolean linked,
                          UnaryOperator<Predicate<CommandSourceStack>> wrap) {
        for (String name : linked ? NAMES : Stream.concat(NAMES.stream(), CHAT.stream()).toList()) {
            CommandNode<CommandSourceStack> vanilla = dispatcher.getRoot().getChild(name);
            if (vanilla != null && dispatcher.getRoot().getChild("minecraft:" + name) == null) {
                Predicate<CommandSourceStack> requirement = vanilla.getRequirement();
                if (CHAT.contains(name)) {
                    // Keep the vanilla copy for console and functions without adding a way around DM preferences.
                    requirement = wrap.apply(new SourcelessRequirement(
                            source -> (!(source.getEntity() instanceof ServerPlayer) || FunctionCalls.running())
                                    && vanilla.getRequirement().test(source),
                            context -> SourcelessRequirement.vanilla(vanilla.getRequirement(), context)));
                }
                dispatcher.getRoot().addChild(copy(vanilla, "minecraft:" + name, requirement));
            }
        }
    }

    /**
     * Replaces the vanilla root {@code name} with a switch between Moonbase and {@code /minecraft:<name>}. Returns
     * false, leaving vanilla in place, when there is no vanilla root or Brigadier cannot be modified.
     */
    static boolean replace(CommandDispatcher<CommandSourceStack> dispatcher, String name,
                           UnaryOperator<Predicate<CommandSourceStack>> wrap,
                           CommandTree.Arguments<CommandSourceStack> arguments,
                           BiPredicate<ServerPlayer, String> moonbaseHandles, CommandTree.Values<CommandSourceStack> values,
                           Moonbase moonbase) {
        RootCommandNode<CommandSourceStack> root = dispatcher.getRoot();
        CommandNode<CommandSourceStack> vanilla = root.getChild(name);
        CommandNode<CommandSourceStack> namespaced = root.getChild("minecraft:" + name);
        if (vanilla == null || namespaced == null || !remove(root, name)) {
            return false;
        }
        retarget(root, vanilla, namespaced);
        Predicate<CommandSourceStack> vanillaAllowed = namespaced.getRequirement();
        Predicate<CommandSourceStack> moonbaseRuns = source ->
                source.getEntity() instanceof ServerPlayer player && moonbaseHandles.test(player, name);
        var literal = Commands.literal(name)
                .requires(wrap.apply(new SourcelessRequirement(
                        source -> vanillaAllowed.test(source) || moonbaseRuns.test(source),
                        context -> SourcelessRequirement.vanilla(vanillaAllowed, context))))
                .executes(context -> route(dispatcher, context, name, "", moonbaseHandles, moonbase))
                .then(RequiredArgumentBuilder.<CommandSourceStack, Object>argument("args", greedy(arguments))
                        .requires(wrap.apply(new SourcelessRequirement(moonbaseRuns.negate(), context -> true)))
                        // Brigadier suggests from every child, usable or not, so skip players who run Moonbase.
                        .suggests(ServerSuggestions.of((source, builder) -> moonbaseRuns.test(source)
                                ? builder.buildFuture() : vanillaSuggestions(dispatcher, source, name, builder)))
                        .executes(context -> route(dispatcher, context, name,
                                String.join(" ", CommandTree.arguments(context)), moonbaseHandles, moonbase)));
        CommandTree.attach(literal, name, arguments, wrap.apply(moonbaseRuns), values,
                (context, args) -> route(dispatcher, context.getSource(), name, String.join(" ", args),
                        moonbaseHandles, moonbase));
        dispatcher.register(literal);
        return true;
    }

    @SuppressWarnings("unchecked")
    private static com.mojang.brigadier.arguments.ArgumentType<Object> greedy(
            CommandTree.Arguments<CommandSourceStack> arguments) {
        return (com.mojang.brigadier.arguments.ArgumentType<Object>) arguments.greedy();
    }

    private static int route(CommandDispatcher<CommandSourceStack> dispatcher, CommandContext<CommandSourceStack> context,
                             String name, String args, BiPredicate<ServerPlayer, String> moonbaseHandles, Moonbase moonbase) {
        return route(dispatcher, context.getSource(), name, args, moonbaseHandles, moonbase);
    }

    private static int route(CommandDispatcher<CommandSourceStack> dispatcher, CommandSourceStack source,
                             String name, String args, BiPredicate<ServerPlayer, String> moonbaseHandles, Moonbase moonbase) {
        // Functions always run vanilla, even when a player runs them.
        if (source.getEntity() instanceof ServerPlayer player && moonbaseHandles.test(player, name)
                && !FunctionCalls.running()) {
            return moonbase.run(player, name, args.isEmpty() ? new String[0] : args.split("\\s+"));
        }
        // Run the vanilla copy through the server so its errors and feedback reach the source as usual.
        source.getServer().getCommands().performPrefixedCommand(source,
                "minecraft:" + name + (args.isEmpty() ? "" : " " + args));
        return 1;
    }

    private static CompletableFuture<Suggestions> vanillaSuggestions(CommandDispatcher<CommandSourceStack> dispatcher,
                                                                     CommandSourceStack source, String name,
                                                                     SuggestionsBuilder builder) {
        String prefix = "minecraft:" + name + " ";
        int offset = builder.getStart() - prefix.length();
        try {
            return ServerSuggestions.vanilla(dispatcher, source, prefix + builder.getRemaining()).thenApply(suggestions -> Suggestions.create(
                    builder.getInput(), suggestions.getList().stream().map(suggestion -> new Suggestion(
                            StringRange.between(suggestion.getRange().getStart() + offset,
                                    suggestion.getRange().getEnd() + offset),
                            suggestion.getText(), suggestion.getTooltip())).toList()));
        } catch (RuntimeException unavailable) {
            return builder.buildFuture();
        }
    }

    private static CommandNode<CommandSourceStack> copy(CommandNode<CommandSourceStack> vanilla, String label,
                                                       Predicate<CommandSourceStack> requirement) {
        LiteralArgumentBuilder<CommandSourceStack> builder = LiteralArgumentBuilder.<CommandSourceStack>literal(label)
                .requires(requirement).executes(vanilla.getCommand());
        if (vanilla.getRedirect() != null) {
            builder.forward(vanilla.getRedirect(), vanilla.getRedirectModifier(), vanilla.isFork());
        } else {
            vanilla.getChildren().forEach(builder::then);
        }
        return builder.build();
    }

    /**
     * Points root aliases that redirect to a removed vanilla node, such as {@code /tp} and {@code /minecraft:tp} to
     * {@code /teleport}, at its {@code /minecraft:<name>} copy. Since 26.4 the server rejects a command tree whose
     * redirects lead outside it.
     */
    private static void retarget(RootCommandNode<CommandSourceStack> root, CommandNode<CommandSourceStack> removed,
                                 CommandNode<CommandSourceStack> replacement) {
        for (CommandNode<CommandSourceStack> alias : List.copyOf(root.getChildren())) {
            if (alias.getRedirect() == removed && remove(root, alias.getName())) {
                root.addChild(LiteralArgumentBuilder.<CommandSourceStack>literal(alias.getName())
                        .requires(alias.getRequirement()).executes(alias.getCommand())
                        .forward(replacement, alias.getRedirectModifier(), alias.isFork()).build());
            }
        }
    }

    /** Brigadier has no removal API, so the root's child maps are edited directly. */
    private static boolean remove(RootCommandNode<CommandSourceStack> root, String name) {
        try {
            List<Map<?, ?>> maps = new java.util.ArrayList<>();
            for (String field : List.of("children", "literals", "arguments")) {
                Field map = CommandNode.class.getDeclaredField(field);
                map.setAccessible(true);
                maps.add((Map<?, ?>) map.get(root));
            }
            maps.forEach(map -> map.remove(name));
            return true;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            LoggerFactory.getLogger("Moonbase").warn("Moonbase could not replace /{}; the vanilla command stays and "
                    + "Moonbase's is available as /moonbase:{}", name, name, unavailable);
            return false;
        }
    }
}
