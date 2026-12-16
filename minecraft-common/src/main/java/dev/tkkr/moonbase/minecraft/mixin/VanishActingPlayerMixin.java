package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Marks the player whose tick is running, so sounds vanilla plays during it without a source count as theirs. */
@Mixin(ServerPlayer.class)
abstract class VanishActingPlayerMixin {
    @Inject(method = "doCloseContainer", at = @At("RETURN"))
    private void moonbase$finishSilentOpen(CallbackInfo callback) {
        MinecraftVanish.menuClosed((ServerPlayer) (Object) this);
    }

    @Inject(method = {"tick", "doTick"}, at = @At("HEAD"))
    private void moonbase$startActing(CallbackInfo callback) {
        MinecraftVanish.acting((ServerPlayer) (Object) this);
    }

    @Inject(method = {"tick", "doTick"}, at = @At("RETURN"))
    private void moonbase$stopActing(CallbackInfo callback) {
        MinecraftVanish.acting(null);
    }
}
