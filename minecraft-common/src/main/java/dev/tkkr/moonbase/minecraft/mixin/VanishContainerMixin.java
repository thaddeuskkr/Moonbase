package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lets a vanished player open chests, barrels, and ender chests silently: they are not counted as an opener, so the
 * lid stays shut, no sound plays, trapped chests stay off, and sculk sensors hear nothing.
 */
@Mixin(ContainerOpenersCounter.class)
abstract class VanishContainerMixin {
    @Inject(method = "incrementOpeners", at = @At("HEAD"), cancellable = true)
    private void moonbase$openSilently(LivingEntity entity, Level level, BlockPos pos, BlockState state,
            double range, CallbackInfo callback) {
        if (MinecraftVanish.opensSilently(entity)) {
            callback.cancel();
        }
    }

    @Inject(method = "decrementOpeners", at = @At("HEAD"), cancellable = true)
    private void moonbase$closeSilently(LivingEntity entity, Level level, BlockPos pos, BlockState state,
            CallbackInfo callback) {
        if (MinecraftVanish.closesSilently(entity)) {
            callback.cancel();
        }
    }

    /** Leaves a silent opener out of the periodic recount, which would otherwise open the lid for them. */
    @Inject(method = "hasContainerOpen", at = @At("HEAD"), cancellable = true)
    private void moonbase$notCounted(Entity entity, BlockPos pos, CallbackInfoReturnable<Boolean> callback) {
        if (MinecraftVanish.openedSilently(entity)) {
            callback.setReturnValue(false);
        }
    }
}
