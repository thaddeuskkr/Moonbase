package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.world.entity.ContainerUser;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lets a vanished player open shulker boxes silently, which keep their own opener count. */
@Mixin(ShulkerBoxBlockEntity.class)
abstract class VanishShulkerBoxMixin {
    @Inject(method = "startOpen", at = @At("HEAD"), cancellable = true)
    private void moonbase$openSilently(ContainerUser user, CallbackInfo callback) {
        if (MinecraftVanish.opensSilently(user.getLivingEntity())) {
            callback.cancel();
        }
    }

    @Inject(method = "stopOpen", at = @At("HEAD"), cancellable = true)
    private void moonbase$closeSilently(ContainerUser user, CallbackInfo callback) {
        if (MinecraftVanish.closesSilently(user.getLivingEntity())) {
            callback.cancel();
        }
    }
}
