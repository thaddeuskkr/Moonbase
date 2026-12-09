package dev.tkkr.apolune.fabric.forwarding;

import dev.tkkr.apolune.fabric.mixin.ForwardedConnection;
import dev.tkkr.apolune.minecraft.forwarding.ForwardedProfiles;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.networking.v1.ServerLoginConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerLoginNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/** Velocity modern forwarding, adapted from OKTW-Network/FabricProxy-Lite (MIT). */
public final class VelocityForwarding {

    private VelocityForwarding() {
    }

    public static void register() {
        String setting = System.getenv("VELOCITY_FORWARDING_SECRET");
        boolean networked = configuredToUseVelocity();
        if (!networked) {
            return;
        }
        if (setting == null || setting.isBlank()) {
            throw new IllegalStateException("Set VELOCITY_FORWARDING_SECRET to the proxy's modern forwarding secret");
        }
        byte[] secret = setting.getBytes(StandardCharsets.UTF_8);
        ServerLoginConnectionEvents.QUERY_START.register((login, server, sender, synchronizer) -> {
            sender.sendPacket(ForwardedProfiles.CHANNEL, new FriendlyByteBuf(Unpooled.buffer(1)).writeByte(ForwardedProfiles.CURRENT_VERSION));
        });
        ServerLoginNetworking.registerGlobalReceiver(ForwardedProfiles.CHANNEL, (server, login, understood, buffer, synchronizer, sender) -> {
            if (!understood) {
                login.disconnect(Component.literal("Connect through the Velocity proxy."));
                return;
            }
            try {
                ForwardedProfiles.ForwardedPlayer player = ForwardedProfiles.decode(buffer, secret);
                synchronizer.waitFor(server.submit(() -> {
                    ForwardedLogin access = (ForwardedLogin) login;
                    if (!(access.apolune$connection().getRemoteAddress() instanceof InetSocketAddress original)) {
                        login.disconnect(Component.literal("Unable to verify the forwarded connection."));
                        return;
                    }
                    ((ForwardedConnection) access.apolune$connection())
                            .apolune$setAddress(new InetSocketAddress(player.address(), original.getPort()));
                    access.apolune$setProfile(player.profile());
                }));
            } catch (RuntimeException malformed) {
                login.disconnect(Component.literal("Unable to verify forwarding from Velocity."));
            }
        });
    }

    private static boolean configuredToUseVelocity() {
        String proxyUrl = System.getenv("APOLUNE_PROXY_URL");
        return proxyUrl != null && !proxyUrl.isBlank();
    }
}
