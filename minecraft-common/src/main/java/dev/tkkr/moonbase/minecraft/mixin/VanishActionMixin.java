package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Marks the player whose action the server is handling, so sounds vanilla plays for it without a source, such as
 * attacks, thrown items, bows, and pressure plates, count as theirs. Each handler first runs on the network thread
 * and returns there to be rescheduled, so only the server thread marks anyone.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class VanishActionMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = {"handleMovePlayer", "handlePlayerAction", "handleUseItemOn", "handleUseItem", "handleInteract",
            "handleContainerClose", "handlePlayerCommand"}, at = @At("HEAD"))
    private void moonbase$startActing(CallbackInfo callback) {
        if (player.level().getServer().isSameThread()) {
            MinecraftVanish.acting(player);
        }
    }

    @Inject(method = {"handleMovePlayer", "handlePlayerAction", "handleUseItemOn", "handleUseItem", "handleInteract",
            "handleContainerClose", "handlePlayerCommand"}, at = @At("RETURN"))
    private void moonbase$stopActing(CallbackInfo callback) {
        if (player.level().getServer().isSameThread()) {
            MinecraftVanish.acting(null);
        }
    }
}
