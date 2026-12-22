package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.Seat;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class SeatInteractionMixin {
    @Shadow private Vec3 awaitingPositionFromClient;

    // Mounting teleports the rider. Vanilla treats the second hand's use before the
    // teleport acknowledgement as a build limit failure. Keep its block updates.
    @Redirect(method = "handleUseItemOn", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/level/ServerPlayer;sendBuildLimitMessage(ZI)V"))
    private void moonbase$seatClick(ServerPlayer player, boolean high, int limit, ServerboundUseItemOnPacket packet) {
        if (awaitingPositionFromClient != null && Seat.isFollowUp(player, packet)) return;
        player.sendBuildLimitMessage(high, limit);
    }
}
