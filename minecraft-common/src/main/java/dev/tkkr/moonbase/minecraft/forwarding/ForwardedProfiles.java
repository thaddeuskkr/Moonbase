package dev.tkkr.moonbase.minecraft.forwarding;

import com.google.common.collect.ImmutableMultimap;
import com.google.common.net.InetAddresses;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;

/** Velocity modern forwarding profile decoding, adapted from OKTW-Network/FabricProxy-Lite (MIT). */
public final class ForwardedProfiles {
    public static final Identifier CHANNEL = Identifier.fromNamespaceAndPath("velocity", "player_info");
    public static final int CURRENT_VERSION = 4;
    private static final int MAC_BYTES = 32;

    private ForwardedProfiles() {
    }

    public static ForwardedPlayer decode(FriendlyByteBuf buffer, byte[] secret) {
        if (buffer.readableBytes() <= MAC_BYTES) {
            throw new IllegalArgumentException("Incomplete forwarding data");
        }
        byte[] signature = new byte[MAC_BYTES];
        buffer.readBytes(signature);
        byte[] payload = new byte[buffer.readableBytes()];
        buffer.getBytes(buffer.readerIndex(), payload);
        if (!MessageDigest.isEqual(signature, sign(payload, secret))) {
            throw new IllegalArgumentException("Invalid forwarding signature");
        }
        int version = buffer.readVarInt();
        if (version != 1 && version != CURRENT_VERSION) {
            throw new IllegalArgumentException("Unsupported forwarding version " + version);
        }
        InetAddress address = InetAddresses.forString(buffer.readUtf(45));
        var uuid = buffer.readUUID();
        String name = buffer.readUtf(16);
        int count = buffer.readVarInt();
        if (count < 0 || count > 64) {
            throw new IllegalArgumentException("Invalid number of profile properties");
        }
        var properties = ImmutableMultimap.<String, Property>builder();
        for (int index = 0; index < count; index++) {
            String key = buffer.readUtf();
            String value = buffer.readUtf();
            String propertySignature = buffer.readBoolean() ? buffer.readUtf() : null;
            properties.put(key, new Property(key, value, propertySignature));
        }
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("Unexpected forwarding data");
        }
        return new ForwardedPlayer(address, new GameProfile(uuid, name, new PropertyMap(properties.build())));
    }

    private static byte[] sign(byte[] payload, byte[] secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(payload);
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HmacSHA256 is unavailable", impossible);
        }
    }

    public record ForwardedPlayer(InetAddress address, GameProfile profile) {
    }
}
