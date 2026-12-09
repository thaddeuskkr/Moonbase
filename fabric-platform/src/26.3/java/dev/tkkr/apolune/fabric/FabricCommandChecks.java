package dev.tkkr.apolune.fabric;

import net.minecraft.commands.CommandSourceStack;

import java.util.function.Predicate;

final class FabricCommandChecks {
    static com.mojang.brigadier.arguments.ArgumentType<String> arguments() {
        return com.mojang.brigadier.arguments.StringArgumentType.greedyString();
    }

    static Predicate<CommandSourceStack> wrap(Predicate<CommandSourceStack> predicate) {
        return predicate;
    }
}
