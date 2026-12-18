package dev.tkkr.moonbase.minecraft.forwarding.mixin;

import dev.tkkr.moonbase.minecraft.forwarding.ModernForwarding;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.login.ServerboundCustomQueryAnswerPacket;
import net.minecraft.network.protocol.login.custom.CustomQueryAnswerPayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerboundCustomQueryAnswerPacket.class)
abstract class ForwardingAnswerMixin {
    @Inject(method = "readPayload", at = @At("HEAD"), cancellable = true)
    private static void moonbase$answer(int id, FriendlyByteBuf input,
                                       CallbackInfoReturnable<CustomQueryAnswerPayload> callback) {
        if (!ModernForwarding.enabled() || !ModernForwarding.isQuery(id)) {
            return;
        }
        int length = input.readableBytes();
        if (length > ModernForwarding.MAX_PACKET_BYTES) {
            throw new IllegalArgumentException("Forwarding response is too large");
        }
        if (length < 1 || !input.readBoolean()) {
            if (input.isReadable()) {
                throw new IllegalArgumentException("Unexpected forwarding response");
            }
            callback.setReturnValue(null);
            return;
        }
        byte[] bytes = new byte[input.readableBytes()];
        input.readBytes(bytes);
        callback.setReturnValue(new ModernForwarding.Answer(bytes));
    }
}
