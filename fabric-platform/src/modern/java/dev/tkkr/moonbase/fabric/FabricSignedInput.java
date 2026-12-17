package dev.tkkr.moonbase.fabric;

import dev.tkkr.moonbase.minecraft.SignedInput;
import dev.tkkr.moonbase.minecraft.ActionPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

final class FabricSignedInput {
    private FabricSignedInput() {
    }

    static void send(net.minecraft.server.level.ServerPlayer player, byte[] data) {
        ServerPlayNetworking.send(player, new ActionPayload(data));
    }

    static void register() {
        PayloadTypeRegistry.serverboundPlay().register(ActionPayload.TYPE, ActionPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ActionPayload.TYPE, ActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ActionPayload.TYPE, (payload, context) -> {
            byte[] reply = SignedInput.action(context.player(), payload.data());
            if (reply != null) {
                send(context.player(), reply);
            }
        });
    }
}
