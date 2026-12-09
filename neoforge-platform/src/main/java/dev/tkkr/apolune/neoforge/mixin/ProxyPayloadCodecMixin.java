package dev.tkkr.apolune.neoforge.mixin;

import dev.tkkr.apolune.neoforge.NeoForgeProxyPayload;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({ServerboundCustomPayloadPacket.class, ClientboundCustomPayloadPacket.class})
abstract class ProxyPayloadCodecMixin {
    @Inject(method = "lambda$static$0", at = @At("HEAD"), cancellable = true)
    private static void apolune$proxyPayload(Identifier channel,
            CallbackInfoReturnable<StreamCodec<FriendlyByteBuf, ? extends CustomPacketPayload>> callback) {
        var codec = NeoForgeProxyPayload.codec(channel);
        if (codec != null) {
            callback.setReturnValue(codec);
        }
    }
}
