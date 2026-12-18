package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class PowerToolSwingMixin {
    @Shadow public ServerPlayer player;
    @Unique private int moonbase$otherSwing = -1;

    @Inject(method = "handleAttack", at = @At("RETURN"))
    private void moonbase$otherAction(CallbackInfo callback) {
        moonbase$otherSwing = player.tickCount;
    }

    @Inject(method = "handlePunch", at = @At("RETURN"))
    private void moonbase$punch(CallbackInfo callback) {
        if (moonbase$otherSwing != player.tickCount) {
            MinecraftUtilities.usePowerTool(player);
        }
    }
}
