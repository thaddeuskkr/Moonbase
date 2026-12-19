package dev.tkkr.moonbase.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.tkkr.moonbase.fabric.forwarding.ForwardedLogin;
import dev.tkkr.moonbase.fabric.forwarding.ForwardingQuery;
import dev.tkkr.moonbase.fabric.forwarding.VelocityForwarding;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLoginPacketListenerImpl.class)
abstract class ForwardingLoginMixin implements ForwardedLogin {
    @Unique private final ForwardingQuery moonbase$forwarding = new ForwardingQuery();

    @Override
    public ForwardingQuery moonbase$forwarding() {
        return moonbase$forwarding;
    }

    @ModifyExpressionValue(method = "handleHello", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;usesAuthentication()Z"))
    private boolean moonbase$delegateAuthentication(boolean vanilla) {
        return VelocityForwarding.usesAuthentication(vanilla);
    }

    @Inject(method = "handleHello", at = @At("HEAD"), cancellable = true)
    private void moonbase$queryBeforeLoginEvents(ServerboundHelloPacket packet, CallbackInfo callback) {
        if (VelocityForwarding.sendEarlyQuery((ServerLoginPacketListenerImpl) (Object) this)) {
            callback.cancel();
        }
    }
}
