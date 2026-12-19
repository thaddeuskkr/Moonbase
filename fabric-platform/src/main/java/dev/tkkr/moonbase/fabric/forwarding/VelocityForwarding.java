package dev.tkkr.moonbase.fabric.forwarding;

import com.mojang.authlib.GameProfile;
import dev.tkkr.moonbase.fabric.mixin.ForwardedConnection;
import dev.tkkr.moonbase.minecraft.forwarding.ForwardedProfiles;
import io.netty.buffer.Unpooled;
import me.drex.vanillapermissions.util.JoinCache;
import net.fabricmc.fabric.api.networking.v1.LoginPacketSender;
import net.fabricmc.fabric.api.networking.v1.ServerLoginConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerLoginNetworking;
import net.fabricmc.fabric.impl.networking.PacketListenerExtensions;
import net.fabricmc.fabric.impl.networking.server.ServerLoginNetworkAddon;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;

import java.net.InetSocketAddress;

/** Velocity modern forwarding, adapted from OKTW-Network/FabricProxy-Lite (MIT). */
public final class VelocityForwarding {
    private static ForwardingSettings settings;

    private VelocityForwarding() {
    }

    public static void register() {
        settings = ForwardingSettings.load();
        if (!settings.enabled()) {
            return;
        }
        ServerLoginConnectionEvents.QUERY_START.register((login, server, sender, synchronizer) ->
                startQuery((ForwardedLogin) login, sender, synchronizer));
        ServerLoginNetworking.registerGlobalReceiver(ForwardedProfiles.CHANNEL, (server, login, understood, buffer, synchronizer, sender) -> {
            if (!understood) {
                login.disconnect(Component.literal(settings.disconnectMessage()));
                return;
            }
            try {
                ForwardedProfiles.ForwardedPlayer player = ForwardedProfiles.decode(buffer, settings.secret());
                synchronizer.waitFor(server.submit(() -> {
                    ForwardedLogin access = (ForwardedLogin) login;
                    var connection = access.moonbase$connection();
                    if (!connection.isConnected()) {
                        return;
                    }
                    if (!(connection.getRemoteAddress() instanceof InetSocketAddress original)) {
                        login.disconnect(Component.literal("Unable to verify the forwarded connection."));
                        return;
                    }
                    ((ForwardedConnection) connection)
                            .moonbase$setAddress(new InetSocketAddress(player.address(), original.getPort()));
                    GameProfile profile = player.profile();
                    access.moonbase$setProfile(profile);
                    var forwarding = access.moonbase$forwarding();
                    if (forwarding.resumeHello()) {
                        login.handleHello(new ServerboundHelloPacket(profile.name(), profile.id()));
                        access.moonbase$setProfile(profile);
                    }
                    forwarding.verified.complete(profile);
                }));
            } catch (RuntimeException malformed) {
                login.disconnect(Component.literal("Unable to verify forwarding from Velocity."));
            }
        });
    }

    public static boolean usesAuthentication(boolean vanilla) {
        return vanilla && !(enabled() && settings.onlineMode());
    }

    public static boolean repairsMessageChain() {
        return enabled() && settings.messageChain();
    }

    static void startQuery(ForwardedLogin login, LoginPacketSender sender,
                           ServerLoginNetworking.LoginSynchronizer synchronizer) {
        var connection = login.moonbase$connection();
        var forwarding = login.moonbase$forwarding();
        // Floodgate can start verification without passing the hello packet to vanilla.
        if (!connection.isMemoryConnection() && forwarding.begin(ForwardingQuery.Phase.QUERY_START)) {
            synchronizer.waitFor(forwarding.verified.thenCompose(profile -> JoinCache.cache(profile, connection)));
            sender.sendPacket(ForwardedProfiles.CHANNEL, query());
        }
    }

    public static boolean waitsForForwardedProfile(ServerLoginPacketListenerImpl login) {
        return enabled() && ((ForwardedLogin) login).moonbase$forwarding().startedAtQueryStart();
    }

    @SuppressWarnings("UnstableApiUsage")
    public static boolean sendEarlyQuery(ServerLoginPacketListenerImpl login) {
        if (!enabled() || !settings.earlySend()) {
            return false;
        }
        ForwardedLogin access = (ForwardedLogin) login;
        if (access.moonbase$profile() != null || access.moonbase$connection().isMemoryConnection()) {
            return false;
        }
        if (!access.moonbase$forwarding().begin(ForwardingQuery.Phase.HELLO)) {
            return true;
        }
        ServerLoginNetworkAddon addon = (ServerLoginNetworkAddon) ((PacketListenerExtensions) login).getAddon();
        access.moonbase$connection().send(addon.createPacket(ForwardedProfiles.CHANNEL, query()));
        return true;
    }

    private static boolean enabled() {
        return settings != null && settings.enabled();
    }

    private static FriendlyByteBuf query() {
        return new FriendlyByteBuf(Unpooled.buffer(1)).writeByte(ForwardedProfiles.CURRENT_VERSION);
    }
}
