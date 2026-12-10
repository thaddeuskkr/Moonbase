package dev.tkkr.moonbase.minecraft;

import com.mojang.brigadier.arguments.ArgumentType;
import net.minecraft.commands.arguments.StringArgument;

/**
 * Argument types for commands registered without a platform-specific type. Since 26.4 the command tree accepts only
 * Minecraft's serializable argument types, so plain Brigadier strings fail the server load.
 */
final class CommandArguments {
    private CommandArguments() {
    }

    static ArgumentType<String> greedyString() {
        return StringArgument.greedyString();
    }
}
