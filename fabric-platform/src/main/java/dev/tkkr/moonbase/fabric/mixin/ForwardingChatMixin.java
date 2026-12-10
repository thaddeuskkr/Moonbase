package dev.tkkr.apolune.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.tkkr.apolune.fabric.forwarding.VelocityForwarding;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ForwardingChatMixin {
    @ModifyReturnValue(method = "getSignedMessage", at = @At("RETURN"))
    private PlayerChatMessage apolune$repairForwardedChat(PlayerChatMessage vanilla,
            ServerboundChatPacket packet, LastSeenMessages lastSeen) {
        return VelocityForwarding.repairsMessageChain() ? PlayerChatMessage.system(packet.message()) : vanilla;
    }
}
