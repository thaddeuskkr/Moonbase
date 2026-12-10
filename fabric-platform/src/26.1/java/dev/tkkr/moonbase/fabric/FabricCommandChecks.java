package dev.tkkr.moonbase.fabric;

import net.minecraft.commands.CommandSourceStack;

import java.util.function.Predicate;

public final class FabricCommandChecks {
    static com.mojang.brigadier.arguments.ArgumentType<String> arguments() {
        return com.mojang.brigadier.arguments.StringArgumentType.greedyString();
    }

    public static Predicate<CommandSourceStack> wrap(Predicate<CommandSourceStack> predicate) {
        return predicate;
    }

    public static com.mojang.brigadier.arguments.ArgumentType<String> word() {
        return com.mojang.brigadier.arguments.StringArgumentType.word();
    }

    public static com.mojang.brigadier.arguments.ArgumentType<Integer> operatorLevel() {
        return com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 4);
    }

    public static boolean canParse(CommandSourceStack source, String input) {
        var parsed = source.getServer().getCommands().getDispatcher().parse(input, source);
        return net.minecraft.commands.Commands.getParseException(parsed) == null;
    }

    public static java.util.Collection<String> path(
            CommandSourceStack source, com.mojang.brigadier.tree.CommandNode<CommandSourceStack> node) {
        return source.getServer().getCommands().getDispatcher().getPath(node);
    }
}
