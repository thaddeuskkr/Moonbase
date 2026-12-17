package dev.tkkr.moonbase.forge;

import dev.tkkr.moonbase.minecraft.NativePlaceholderProtocol;

import dev.tkkr.moonbase.link.BackendActions;
import dev.tkkr.moonbase.minecraft.SignedInput;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.network.CustomPayloadEvent;
import net.minecraftforge.network.ForgePayload;
import net.minecraftforge.network.ChannelBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.UUID;

final class ForgePlaceholderBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("Moonbase");
    private static final String ITEM_CHANNEL = "moonbase:item";
    private static final String COORDINATE_CHANNEL = "moonbase:coords";

    private ForgePlaceholderBridge() {
    }

    static void sendAction(ServerPlayer player, byte[] data) {
        player.connection.send(new ClientboundCustomPayloadPacket(ForgePayload.create(
                net.minecraft.resources.Identifier.parse(BackendActions.CHANNEL), output -> output.writeBytes(data))));
    }

    static void register() {
        for (String channel : new String[]{ITEM_CHANNEL, COORDINATE_CHANNEL, BackendActions.CHANNEL}) {
            ChannelBuilder.named(channel).optional().eventNetworkChannel().addListener(ForgePlaceholderBridge::handle);
        }
    }

    private static void handle(CustomPayloadEvent event) {
        var context = event.getSource();
        if (!context.isServerSide()) {
            return;
        }
        String channel = event.getChannel().toString();
        if (channel.equals(BackendActions.CHANNEL)) {
            context.setPacketHandled(true);
            FriendlyByteBuf data = event.getPayload();
            ServerPlayer sender = context.getSender();
            if (sender != null && data != null && data.readableBytes() <= BackendActions.MAX_BYTES) {
                byte[] frame = new byte[data.readableBytes()];
                data.readBytes(frame);
                context.enqueueWork(() -> {
                    byte[] reply = SignedInput.action(sender, frame);
                    if (reply != null) {
                        sendAction(sender, reply);
                    }
                });
            }
            return;
        }
        if (!channel.equals(ITEM_CHANNEL) && !channel.equals(COORDINATE_CHANNEL)) {
            return;
        }
        context.setPacketHandled(true);
        FriendlyByteBuf payload = event.getPayload();
        ServerPlayer player = context.getSender();
        if (payload == null || player == null) {
            return;
        }
        byte[] request = new byte[payload.readableBytes()];
        payload.readBytes(request);
        final UUID requestId;
        try {
            requestId = NativePlaceholderProtocol.requestId(request);
        } catch (IOException malformedRequest) {
            LOGGER.warn("Ignored a malformed Moonbase placeholder request");
            return;
        }
        var responseChannel = event.getChannel();
        context.enqueueWork(() -> {
            try {
                byte[] response = channel.equals(COORDINATE_CHANNEL)
                        ? coordinateResponse(player, requestId)
                        : itemResponse(player, requestId);
                player.connection.send(new ClientboundCustomPayloadPacket(
                        ForgePayload.create(responseChannel, output -> output.writeBytes(response))));
            } catch (IOException responseFailure) {
                LOGGER.warn("Could not encode a Moonbase placeholder response", responseFailure);
            }
        });
    }

    private static byte[] itemResponse(ServerPlayer player, UUID requestId) throws IOException {
        ItemStack item = player.getMainHandItem();
        boolean present = !item.isEmpty();
        return NativePlaceholderProtocol.itemResponse(
                requestId,
                present,
                present ? BuiltInRegistries.ITEM.getKey(item.getItem()).toString() : "",
                present ? item.getCount() : 0,
                present ? item.getHoverName().getString() : "");
    }

    private static byte[] coordinateResponse(ServerPlayer player, UUID requestId) throws IOException {
        return NativePlaceholderProtocol.coordinateResponse(
                requestId,
                player.getBlockX(),
                player.getBlockY(),
                player.getBlockZ(),
                player.level().dimension().identifier().toString());
    }
}
