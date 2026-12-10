package dev.tkkr.moonbase.neoforge;

import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.minecraft.forwarding.ForwardedProfiles;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.login.custom.CustomQueryAnswerPayload;
import net.minecraft.network.protocol.login.custom.CustomQueryPayload;
import net.minecraft.resources.Identifier;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ThreadLocalRandom;

public final class NeoForgeForwarding {
    private static final int QUERY_PREFIX = 0x3a000000;
    private static final int QUERY_MASK = 0xff000000;
    public static final int MAX_PACKET_BYTES = 65536;
    public static final boolean ENABLED = BackendLink.configured();

    private NeoForgeForwarding() {
    }

    public static void validate() {
        if (ENABLED) {
            secret();
        }
    }

    public static byte[] secret() {
        String secret = System.getenv("VELOCITY_FORWARDING_SECRET");
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("Set VELOCITY_FORWARDING_SECRET to the proxy's modern forwarding secret");
        }
        return secret.getBytes(StandardCharsets.UTF_8);
    }

    public static int nextQuery() {
        return QUERY_PREFIX | ThreadLocalRandom.current().nextInt(1 << 24);
    }

    public static boolean isQuery(int transactionId) {
        return (transactionId & QUERY_MASK) == QUERY_PREFIX;
    }

    public record Query() implements CustomQueryPayload {
        @Override public Identifier id() { return ForwardedProfiles.CHANNEL; }
        @Override public void write(FriendlyByteBuf output) { output.writeByte(ForwardedProfiles.CURRENT_VERSION); }
    }

    public record Answer(byte[] data) implements CustomQueryAnswerPayload {
        @Override public void write(FriendlyByteBuf output) { output.writeBytes(data); }

        public ForwardedProfiles.ForwardedPlayer verify() {
            FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(data));
            try {
                return ForwardedProfiles.decode(buffer, secret());
            } finally {
                buffer.release();
            }
        }
    }
}
