package dev.tkkr.moonbase.minecraft;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.permissions.PermissionSetSupplier;

import java.util.function.Predicate;

/**
 * A command requirement that also answers when no command source is known. Since 26.4 the server checks
 * requirements against parse contexts, and a function loaded from a data pack is parsed with only a permission set.
 */
public record SourcelessRequirement(Predicate<CommandSourceStack> source, Predicate<PermissionSetSupplier> sourceless)
        implements Predicate<CommandSourceStack> {
    @Override
    public boolean test(CommandSourceStack stack) {
        return source.test(stack);
    }

    /**
     * Answers for a context without a source the way {@code requirement}, the requirement of a vanilla node, would.
     * Vanilla permission checks and Brigadier's default requirement accept any context; a requirement that needs a
     * command source fails.
     */
    @SuppressWarnings("unchecked")
    public static boolean vanilla(Predicate<CommandSourceStack> requirement, PermissionSetSupplier supplier) {
        if (requirement instanceof SourcelessRequirement known) {
            return known.sourceless().test(supplier);
        }
        try {
            return ((Predicate<Object>) (Predicate<?>) requirement).test(supplier);
        } catch (ClassCastException needsSource) {
            return false;
        }
    }

    /** Evaluates {@code requirement} without a source: false unless it is a {@link SourcelessRequirement}. */
    public static boolean testWithoutSource(Predicate<?> requirement, PermissionSetSupplier supplier) {
        return requirement instanceof SourcelessRequirement known && known.sourceless().test(supplier);
    }
}
