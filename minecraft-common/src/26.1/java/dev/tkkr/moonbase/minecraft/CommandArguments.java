package dev.tkkr.moonbase.minecraft;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;

/** Argument types for commands registered without a platform-specific type. */
final class CommandArguments {
    private CommandArguments() {
    }

    static ArgumentType<String> greedyString() {
        return StringArgumentType.greedyString();
    }
}
