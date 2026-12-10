package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.link.BackendActions;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record ActionPayload(byte[] data) implements CustomPacketPayload {
    public static final Type<ActionPayload> TYPE = new Type<>(Identifier.parse(BackendActions.CHANNEL));
    public static final StreamCodec<RegistryFriendlyByteBuf, ActionPayload> CODEC = StreamCodec.of(
            (buffer, payload) -> buffer.writeBytes(payload.data()),
            buffer -> {
                int length = buffer.readableBytes();
                if (length > BackendActions.MAX_BYTES) {
                    buffer.skipBytes(length);
                    return new ActionPayload(new byte[0]);
                }
                byte[] data = new byte[length];
                buffer.readBytes(data);
                return new ActionPayload(data);
            });

    @Override public Type<ActionPayload> type() { return TYPE; }
}
