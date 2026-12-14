package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import dev.tkkr.moonbase.minecraft.VanishTracker;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
abstract class VanishTrackerMixin implements VanishTracker {
    @Shadow @Final private Entity entity;

    @Shadow public abstract void removePlayer(ServerPlayer player);

    @Shadow public abstract void updatePlayers(List<ServerPlayer> players);

    @Override
    public void moonbase$updatePlayers(List<ServerPlayer> players) {
        updatePlayers(players);
    }

    @Inject(method = "updatePlayer", at = @At("HEAD"), cancellable = true)
    private void moonbase$hide(ServerPlayer viewer, CallbackInfo callback) {
        if (entity instanceof ServerPlayer target && !MinecraftVanish.canSee(viewer, target)) {
            removePlayer(viewer);
            callback.cancel();
        }
    }
}
