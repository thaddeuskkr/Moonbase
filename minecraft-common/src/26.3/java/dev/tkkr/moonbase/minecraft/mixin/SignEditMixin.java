package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftSigns;
import dev.tkkr.moonbase.minecraft.MinecraftSignSide;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
abstract class SignEditMixin {
    @Inject(method = "openTextEdit", at = @At("HEAD"), cancellable = true)
    private void moonbase$edit(SignBlockEntity sign, SignTextSlot side, CallbackInfo callback) {
        var player = (ServerPlayer) (Object) this;
        if (MinecraftSigns.open(player, sign, MinecraftSignSide.snapshot(player, sign, side))) {
            callback.cancel();
        }
    }
}
