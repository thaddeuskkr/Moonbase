package dev.tkkr.moonbase.neoforge;

import dev.tkkr.moonbase.link.BackendActions;
import dev.tkkr.moonbase.minecraft.NativePlaceholderProtocol;
import dev.tkkr.moonbase.minecraft.SignedInput;
import dev.tkkr.moonbase.minecraft.forwarding.ModernForwarding;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;

public record NeoForgeProxyPayload(Identifier channel, byte[] data) implements CustomPacketPayload {
    private static final String ITEMS = "moonbase:item";
    private static final String COORDINATES = "moonbase:coords";
    private static final Set<String> CHANNELS = Set.of(ITEMS, COORDINATES, BackendActions.CHANNEL);

    public static StreamCodec<FriendlyByteBuf, NeoForgeProxyPayload> codec(Identifier channel) {
        if (!ModernForwarding.enabled() || !CHANNELS.contains(channel.toString())) {
            return null;
        }
        return StreamCodec.of((buffer, payload) -> buffer.writeBytes(payload.data()),
                buffer -> {
                    int count = buffer.readableBytes();
                    if (count > BackendActions.MAX_BYTES) {
                        throw new IllegalArgumentException("Moonbase payload is too large");
                    }
                    byte[] data = new byte[count];
                    buffer.readBytes(data);
                    return new NeoForgeProxyPayload(channel, data);
                });
    }

    static void sendAction(ServerPlayer player, byte[] data) {
        player.connection.send(new ClientboundCustomPayloadPacket(
                new NeoForgeProxyPayload(Identifier.parse(BackendActions.CHANNEL), data)));
    }

    public void handle(ServerPlayer player) {
        byte[] reply;
        try {
            reply = switch (channel.toString()) {
                case BackendActions.CHANNEL -> SignedInput.action(player, data);
                case ITEMS -> item(player, NativePlaceholderProtocol.requestId(data));
                case COORDINATES -> NativePlaceholderProtocol.coordinateResponse(
                        NativePlaceholderProtocol.requestId(data), player.getBlockX(), player.getBlockY(),
                        player.getBlockZ(), player.level().dimension().identifier().toString());
                default -> null;
            };
        } catch (IOException invalid) {
            return;
        }
        if (reply != null) {
            player.connection.send(new ClientboundCustomPayloadPacket(new NeoForgeProxyPayload(channel, reply)));
        }
    }

    private static byte[] item(ServerPlayer player, UUID request) throws IOException {
        var item = player.getMainHandItem();
        if (item.isEmpty()) {
            return NativePlaceholderProtocol.itemResponse(request, false, "", 0, "");
        }
        return NativePlaceholderProtocol.itemResponse(request, true,
                BuiltInRegistries.ITEM.getKey(item.getItem()).toString(), item.getCount(), item.getHoverName().getString());
    }

    @Override public Type<NeoForgeProxyPayload> type() { return new Type<>(channel); }
}
