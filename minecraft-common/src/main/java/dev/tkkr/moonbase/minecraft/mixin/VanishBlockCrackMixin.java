package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ServerLevel.class)
abstract class VanishBlockCrackMixin {
    /** Hides the cracks a vanished player makes while mining from players who cannot see them. */
    @Redirect(method = "destroyBlockProgress", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private void moonbase$hideVanishedCracks(ServerGamePacketListenerImpl connection, Packet<?> packet, int id,
            BlockPos pos, int progress) {
        if (!(((ServerLevel) (Object) this).getEntity(id) instanceof ServerPlayer breaker)
                || MinecraftVanish.canSee(connection.player, breaker)) {
            connection.send(packet);
        }
    }
}
