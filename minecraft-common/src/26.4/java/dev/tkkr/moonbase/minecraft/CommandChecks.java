package dev.tkkr.moonbase.minecraft;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ServerPlayerSuggestionContext;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSetSupplier;

import java.util.function.Predicate;

/**
 * Adapts command requirements for Forge and NeoForge. Since 26.4 the server copies the command tree into parse and
 * suggestion trees whose requirements must be vanilla permission checks, tested against a parse or suggestion
 * context instead of a command source. Moonbase's {@code commandmixin} hooks accept {@link Requirement} in those
 * trees and attach the command source to the parse contexts the server creates.
 */
public final class CommandChecks {
    private CommandChecks() {
    }

    @SuppressWarnings("unchecked")
    static Predicate<CommandSourceStack> wrap(Predicate<CommandSourceStack> requirement) {
        return (Predicate<CommandSourceStack>) (Predicate<?>) new Requirement(requirement);
    }

    /** A Moonbase requirement, tested against the command source behind a context. */
    public record Requirement(Predicate<CommandSourceStack> requirement) implements Predicate<PermissionSetSupplier> {
        @Override
        public boolean test(PermissionSetSupplier context) {
            CommandSourceStack source = source(context);
            return source != null ? requirement.test(source)
                    : SourcelessRequirement.testWithoutSource(requirement, context);
        }
    }

    /** The command source behind {@code context}, or null when the context has none, such as a function being loaded. */
    static CommandSourceStack source(PermissionSetSupplier context) {
        if (context instanceof CommandSourceStack source) {
            return source;
        }
        if (context instanceof SourceParseContext parse) {
            return parse.source();
        }
        if (context instanceof ServerPlayerSuggestionContext suggestion
                && suggestion.entity() instanceof ServerPlayer player) {
            return player.createCommandSourceStack();
        }
        return null;
    }
}
