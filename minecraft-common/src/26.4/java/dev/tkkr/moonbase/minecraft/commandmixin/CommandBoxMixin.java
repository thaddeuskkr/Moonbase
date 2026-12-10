package dev.tkkr.moonbase.minecraft.commandmixin;

import com.mojang.brigadier.tree.CommandNode;
import dev.tkkr.moonbase.minecraft.CommandChecks;
import net.minecraft.commands.CommandBox;
import net.minecraft.server.permissions.PermissionSetSupplier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Predicate;

/** Lets Moonbase requirements into the parse and suggestion trees, which otherwise accept only vanilla checks. */
@Mixin(CommandBox.class)
abstract class CommandBoxMixin {
    @Inject(method = "canNodeRun", at = @At("HEAD"), cancellable = true)
    private static void moonbase$canNodeRun(CommandNode<? extends PermissionSetSupplier> node,
                                            PermissionSetSupplier context, CallbackInfoReturnable<Boolean> result) {
        if (node.getRequirement() instanceof CommandChecks.Requirement requirement) {
            result.setReturnValue(requirement.test(context));
        }
    }

    @Inject(method = "convertNodePermissionCheck", at = @At("HEAD"), cancellable = true)
    @SuppressWarnings("unchecked")
    private static <T extends PermissionSetSupplier> void moonbase$convert(
            Predicate<? extends PermissionSetSupplier> check, CallbackInfoReturnable<Predicate<T>> result) {
        if (check instanceof CommandChecks.Requirement requirement) {
            result.setReturnValue((Predicate<T>) (Predicate<?>) requirement);
        }
    }
}
