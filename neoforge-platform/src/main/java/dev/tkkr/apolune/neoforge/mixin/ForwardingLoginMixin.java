package dev.tkkr.apolune.neoforge.mixin;

import com.mojang.authlib.GameProfile;
import dev.tkkr.apolune.neoforge.NeoForgeForwarding;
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
    @Shadow private GameProfile authenticatedProfile;
    @Shadow public abstract void disconnect(Component reason);

    @Unique private volatile int apolune$query;
    @Unique private boolean apolune$verified;

    @Inject(method = "verifyLoginAndFinishConnectionSetup", at = @At("HEAD"), cancellable = true)
    private void apolune$waitForProxy(GameProfile profile, CallbackInfo callback) {
        if (!NeoForgeForwarding.ENABLED || apolune$verified) {
            return;
        }
        if (apolune$query == 0) {
            apolune$query = NeoForgeForwarding.nextQuery();
            connection.send(new ClientboundCustomQueryPacket(apolune$query, new NeoForgeForwarding.Query()));
        }
        callback.cancel();
    }

    @Inject(method = "handleCustomQueryPacket", at = @At("HEAD"), cancellable = true)
    private void apolune$forwardedProfile(ServerboundCustomQueryAnswerPacket packet, CallbackInfo callback) {
        if (!NeoForgeForwarding.ENABLED || apolune$query == 0 || packet.transactionId() != apolune$query) {
            return;
        }
        callback.cancel();
        server.execute(() -> {
            if (apolune$verified) {
                return;
            }
            try {
                if (packet.payload() instanceof NeoForgeForwarding.Answer answer
                        && connection.getRemoteAddress() instanceof InetSocketAddress remote) {
                    var player = answer.verify();
                    ((ForwardingConnectionAccessor) connection)
                            .apolune$address(new InetSocketAddress(player.address(), remote.getPort()));
                    authenticatedProfile = player.profile();
                    apolune$verified = true;
                    return;
                }
            } catch (RuntimeException invalid) {
                // Authentication failed. Let the server close this connection.
            }
            disconnect(Component.literal("Unable to verify forwarding from Velocity."));
        });
    }
}
