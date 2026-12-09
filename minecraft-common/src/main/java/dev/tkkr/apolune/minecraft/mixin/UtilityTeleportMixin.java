package dev.tkkr.apolune.minecraft.mixin;

import dev.tkkr.apolune.minecraft.MinecraftUtilities;
import dev.tkkr.apolune.utility.UtilityCommands.Position;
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
    @Unique private Position apolune$beforeTransition;
    @Unique private Position apolune$beforeTeleport;

    @Inject(method = "die", at = @At("TAIL"))
    private void apolune$rememberDeathPosition(DamageSource source, CallbackInfo callback) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        if (player.isDeadOrDying()) {
            MinecraftUtilities.died(player);
        }
    }

    @Inject(method = "teleport(Lnet/minecraft/world/level/portal/TeleportTransition;)Lnet/minecraft/server/level/ServerPlayer;",
            at = @At("HEAD"))
    private void apolune$beforeTransition(CallbackInfoReturnable<ServerPlayer> callback) {
        apolune$beforeTransition = MinecraftUtilities.capturePosition((ServerPlayer) (Object) this);
    }

    @Inject(method = "teleport(Lnet/minecraft/world/level/portal/TeleportTransition;)Lnet/minecraft/server/level/ServerPlayer;",
            at = @At("RETURN"))
    private void apolune$afterTransition(CallbackInfoReturnable<ServerPlayer> callback) {
        if (callback.getReturnValue() != null) {
            MinecraftUtilities.rememberTeleport(callback.getReturnValue(), apolune$beforeTransition);
        }
        apolune$beforeTransition = null;
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FFZ)Z", at = @At("HEAD"))
    private void apolune$beforeTeleport(CallbackInfoReturnable<Boolean> callback) {
        apolune$beforeTeleport = MinecraftUtilities.capturePosition((ServerPlayer) (Object) this);
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FFZ)Z", at = @At("RETURN"))
    private void apolune$afterTeleport(CallbackInfoReturnable<Boolean> callback) {
        if (callback.getReturnValueZ()) {
            MinecraftUtilities.rememberTeleport((ServerPlayer) (Object) this, apolune$beforeTeleport);
        }
        apolune$beforeTeleport = null;
    }
}
