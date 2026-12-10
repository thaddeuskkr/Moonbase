package dev.tkkr.moonbase.neoforge.mixin;

import dev.tkkr.moonbase.neoforge.NeoForgeProxyPayload;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ProxyPayloadHandlerMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "handleCustomPayload", at = @At("HEAD"), cancellable = true)
    private void moonbase$receive(ServerboundCustomPayloadPacket packet, CallbackInfo callback) {
        if (packet.payload() instanceof NeoForgeProxyPayload payload) {
            player.level().getServer().execute(() -> payload.handle(player));
            callback.cancel();
        }
    }
}
