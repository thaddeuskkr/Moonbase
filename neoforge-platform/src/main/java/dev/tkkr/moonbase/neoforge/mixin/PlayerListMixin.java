package dev.tkkr.moonbase.neoforge.mixin;

import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerList.class)
abstract class PlayerListMixin {
    @Inject(method = "broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V",
            at = @At("HEAD"), cancellable = true)
    private void moonbase$skipNetworkJoinNotice(Component message, boolean overlay, CallbackInfo callback) {
        if (!overlay && MinecraftVanish.hideAnnouncement(((PlayerList) (Object) this).getServer(), message)) {
            callback.cancel();
        } else if (!BackendLink.configured() && !overlay && MinecraftVanish.suppressed(message)) {
            callback.cancel();
        } else if (BackendLink.configured() && !overlay && message.getContents() instanceof TranslatableContents text) {
            switch (text.getKey()) {
                case "multiplayer.player.joined", "multiplayer.player.joined.renamed", "multiplayer.player.left" ->
                        callback.cancel();
                default -> { }
            }
        }
    }
}
