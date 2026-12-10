package dev.tkkr.moonbase.neoforge.mixin;

import dev.tkkr.moonbase.neoforge.NeoForgeProxyPayload;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Supplies the proxy channel codecs before NeoForge's registry lookup, which otherwise logs a warning for each
 * unregistered payload and falls back to the vanilla discard codec. The proxy, not the client, sends these
 * channels, so they are not negotiated with NeoForge.
 */
@Mixin(NetworkRegistry.class)
abstract class ProxyPayloadCodecMixin {
    @Inject(method = "getCodec", at = @At("HEAD"), cancellable = true)
    private static void moonbase$proxyPayload(Identifier channel, ConnectionProtocol protocol, PacketFlow flow,
            CallbackInfoReturnable<StreamCodec<? super FriendlyByteBuf, ? extends CustomPacketPayload>> callback) {
        if (protocol != ConnectionProtocol.PLAY) {
            return;
        }
        var codec = NeoForgeProxyPayload.codec(channel);
        if (codec != null) {
            callback.setReturnValue(codec);
        }
    }
}
