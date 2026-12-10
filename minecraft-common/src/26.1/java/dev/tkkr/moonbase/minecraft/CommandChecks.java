package dev.tkkr.moonbase.minecraft;

import net.minecraft.commands.CommandSourceStack;

import java.util.function.Predicate;

/** Adapts command requirements for Forge and NeoForge. Before 26.4 the server accepts any predicate. */
final class CommandChecks {
    private CommandChecks() {
    }

    static Predicate<CommandSourceStack> wrap(Predicate<CommandSourceStack> requirement) {
        return requirement;
    }
}
