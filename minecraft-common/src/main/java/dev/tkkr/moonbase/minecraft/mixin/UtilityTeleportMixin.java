package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import dev.tkkr.moonbase.utility.UtilityCommands.Position;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
abstract class UtilityTeleportMixin {
    @Unique private Position moonbase$beforeTransition;
    @Unique private Position moonbase$beforeTeleport;

    @Inject(method = "setLastClientInput", at = @At("TAIL"))
    private void moonbase$movementInput(CallbackInfo callback) {
        MinecraftUtilities.movementInput((ServerPlayer) (Object) this);
    }

    @Inject(method = {"teleportTo(DDD)V", "teleportRelative(DDD)V"}, at = @At("HEAD"), cancellable = true)
    private void moonbase$combatTravel(CallbackInfo callback) {
        if (MinecraftUtilities.combatBlocked((ServerPlayer) (Object) this)) callback.cancel();
    }

    @Inject(method = "die", at = @At("TAIL"))
    private void moonbase$rememberDeathPosition(DamageSource source, CallbackInfo callback) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        if (player.isDeadOrDying()) {
            MinecraftUtilities.died(player);
        }
    }

    @Inject(method = "teleport(Lnet/minecraft/world/level/portal/TeleportTransition;)Lnet/minecraft/server/level/ServerPlayer;",
            at = @At("HEAD"), cancellable = true)
    private void moonbase$beforeTransition(CallbackInfoReturnable<ServerPlayer> callback) {
        if (MinecraftUtilities.combatBlocked((ServerPlayer) (Object) this)) {
            callback.setReturnValue(null);
            return;
        }
        moonbase$beforeTransition = MinecraftUtilities.capturePosition((ServerPlayer) (Object) this);
    }

    @Inject(method = "teleport(Lnet/minecraft/world/level/portal/TeleportTransition;)Lnet/minecraft/server/level/ServerPlayer;",
            at = @At("RETURN"))
    private void moonbase$afterTransition(CallbackInfoReturnable<ServerPlayer> callback) {
        if (callback.getReturnValue() != null) {
            MinecraftUtilities.rememberTeleport(callback.getReturnValue(), moonbase$beforeTransition);
        }
        moonbase$beforeTransition = null;
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FFZ)Z", at = @At("HEAD"), cancellable = true)
    private void moonbase$beforeTeleport(CallbackInfoReturnable<Boolean> callback) {
        if (MinecraftUtilities.combatBlocked((ServerPlayer) (Object) this)) {
            callback.setReturnValue(false);
            return;
        }
        moonbase$beforeTeleport = MinecraftUtilities.capturePosition((ServerPlayer) (Object) this);
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FFZ)Z", at = @At("RETURN"))
    private void moonbase$afterTeleport(CallbackInfoReturnable<Boolean> callback) {
        if (callback.getReturnValueZ()) {
            MinecraftUtilities.rememberTeleport((ServerPlayer) (Object) this, moonbase$beforeTeleport);
        }
        moonbase$beforeTeleport = null;
    }
}
