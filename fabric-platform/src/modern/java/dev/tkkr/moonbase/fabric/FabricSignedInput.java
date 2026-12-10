package dev.tkkr.apolune.fabric;

import dev.tkkr.apolune.minecraft.SignedInput;
import dev.tkkr.apolune.minecraft.ActionPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

final class FabricSignedInput {
    private FabricSignedInput() {
    }

    static void register() {
        PayloadTypeRegistry.serverboundPlay().register(ActionPayload.TYPE, ActionPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ActionPayload.TYPE, ActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ActionPayload.TYPE, (payload, context) -> {
            byte[] reply = SignedInput.action(context.player(), payload.data());
            if (reply != null) {
                ServerPlayNetworking.send(context.player(), new ActionPayload(reply));
            }
        });
    }
}
