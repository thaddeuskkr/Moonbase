package dev.tkkr.moonbase.fabric.test.mixin;

import dev.tkkr.moonbase.fabric.test.ChatCoordination;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Match SignedVelocity's HEAD hook and priority, without depending on one upstream binary.
@Mixin(value = PlayerList.class, priority = 1)
abstract class ChatCoordinationMixin {
    @Inject(
            method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V",
            at = @At("HEAD"), cancellable = true
    )
    private void consumeDecision(CallbackInfo callback) {
        ChatCoordination.consumed++;
        if (ChatCoordination.cancelled) {
            callback.cancel();
        }
    }
}
