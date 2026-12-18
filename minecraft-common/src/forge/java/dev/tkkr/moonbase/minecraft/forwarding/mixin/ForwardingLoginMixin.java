package dev.tkkr.moonbase.minecraft.forwarding.mixin;

import com.mojang.authlib.GameProfile;
import dev.tkkr.moonbase.minecraft.forwarding.ModernForwarding;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.login.ClientboundCustomQueryPacket;
import net.minecraft.network.protocol.login.ServerboundCustomQueryAnswerPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.net.InetSocketAddress;

@Mixin(ServerLoginPacketListenerImpl.class)
abstract class ForwardingLoginMixin {
    @Shadow @Final private MinecraftServer server;
    @Shadow @Final private Connection connection;
    // Renamed to resolvedUserProfile in 26.4.
    @Shadow(aliases = "resolvedUserProfile") private GameProfile authenticatedProfile;
    @Shadow public abstract void disconnect(Component reason);

    @Unique private volatile int moonbase$query;
    @Unique private boolean moonbase$verified;

    @Inject(method = "verifyLoginAndFinishConnectionSetup", at = @At("HEAD"), cancellable = true)
    private void moonbase$waitForProxy(GameProfile profile, CallbackInfo callback) {
        if (!ModernForwarding.enabled() || moonbase$verified) {
            return;
        }
        if (moonbase$query == 0) {
            moonbase$query = ModernForwarding.nextQuery();
            connection.send(new ClientboundCustomQueryPacket(moonbase$query, new ModernForwarding.Query()));
        }
        callback.cancel();
    }

    @Inject(method = "handleCustomQueryPacket", at = @At("HEAD"), cancellable = true)
    private void moonbase$forwardedProfile(ServerboundCustomQueryAnswerPacket packet, CallbackInfo callback) {
        if (!ModernForwarding.enabled() || moonbase$query == 0 || packet.transactionId() != moonbase$query) {
            return;
        }
        callback.cancel();
        server.execute(() -> {
            if (moonbase$verified) {
                return;
            }
            try {
                if (packet.payload() instanceof ModernForwarding.Answer answer
                        && connection.getRemoteAddress() instanceof InetSocketAddress remote) {
                    var player = answer.verify();
                    ((ForwardingConnectionAccessor) connection)
                            .moonbase$address(new InetSocketAddress(player.address(), remote.getPort()));
                    authenticatedProfile = player.profile();
                    moonbase$verified = true;
                    return;
                }
            } catch (RuntimeException invalid) {
                // Authentication failed. Let the server close this connection.
            }
            disconnect(Component.literal("Unable to verify forwarding from Velocity."));
        });
    }
}
