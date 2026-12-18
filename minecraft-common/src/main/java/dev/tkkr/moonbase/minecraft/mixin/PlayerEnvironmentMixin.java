package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.PlayerEnvironment;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(ServerCommonPacketListenerImpl.class)
abstract class PlayerEnvironmentMixin {
    @ModifyVariable(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;)V",
            at = @At("HEAD"), argsOnly = true)
    private Packet<?> moonbase$personalEnvironment(Packet<?> packet) {
        if ((packet instanceof ClientboundSetTimePacket || packet instanceof ClientboundGameEventPacket)
                && (Object) this instanceof ServerGamePacketListenerImpl game) {
            return PlayerEnvironment.outgoing(game, packet);
        }
        return packet;
    }
}
