package dev.tkkr.moonbase.fabric.mixin;

import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerList.class)
abstract class PlayerListMixin {
    // Fabric can fire DISCONNECT on channelInactive, before vanilla processes the logout on the game thread.
    @Inject(method = "remove", at = @At("HEAD"))
    private void moonbase$disconnect(ServerPlayer player, CallbackInfo callback) {
        MinecraftUtilities.disconnect(player);
    }

    @Inject(
            method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V"),
            cancellable = true
    )
    void moonbase$suppressBackendChat(CallbackInfo callback) {
        if (BackendLink.configured()) {
            callback.cancel();
        }
    }
}
