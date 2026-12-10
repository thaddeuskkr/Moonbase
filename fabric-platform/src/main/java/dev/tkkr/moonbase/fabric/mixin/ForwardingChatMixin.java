package dev.tkkr.moonbase.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.tkkr.moonbase.fabric.forwarding.VelocityForwarding;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ForwardingChatMixin {
    @ModifyReturnValue(method = "getSignedMessage", at = @At("RETURN"))
    private PlayerChatMessage moonbase$repairForwardedChat(PlayerChatMessage vanilla,
            ServerboundChatPacket packet, LastSeenMessages lastSeen) {
        return VelocityForwarding.repairsMessageChain() ? PlayerChatMessage.system(packet.message()) : vanilla;
    }
}
