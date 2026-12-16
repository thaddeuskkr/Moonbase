package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.waypoints.WaypointTransmitter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

@Mixin(LivingEntity.class)
abstract class VanishLivingEntityMixin {
    /**
     * Keeps a vanished player off the locator bar of players who cannot see them. The bar tracks players separately
     * from entity tracking, and an existing connection is replaced through this method once it breaks or is remade.
     */
    @Inject(method = "makeWaypointConnectionWith", at = @At("HEAD"), cancellable = true)
    private void moonbase$hideWaypoint(ServerPlayer receiver,
            CallbackInfoReturnable<Optional<WaypointTransmitter.Connection>> callback) {
        if ((Object) this instanceof ServerPlayer source && !MinecraftVanish.canSee(receiver, source)) {
            callback.setReturnValue(Optional.empty());
        }
    }

    /**
     * Makes mobs ignore a vanished player, as they ignore spectators. Every mob targeting and look check goes through
     * {@code TargetingConditions}, which asks this first, so mobs neither target nor watch the player and drop them
     * as a target.
     */
    @Inject(method = "canBeSeenByAnyone", at = @At("HEAD"), cancellable = true)
    private void moonbase$ignoredByMobs(CallbackInfoReturnable<Boolean> callback) {
        if ((Object) this instanceof ServerPlayer player && MinecraftVanish.concealed(player.getUUID())) {
            callback.setReturnValue(false);
        }
    }
}
