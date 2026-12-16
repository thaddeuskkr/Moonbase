package dev.tkkr.moonbase.forge.mixin;

import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = PlayerList.class, remap = false)
abstract class PlayerListMixin {
    @Inject(
            method = "broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V",
            at = @At("HEAD"),
            cancellable = true,
            remap = false
    )
    private void moonbase$suppressVanillaLifecycleMessage(
            Component message,
            boolean overlay,
            CallbackInfo callback
    ) {
        if (overlay || !(message.getContents() instanceof TranslatableContents translated)) {
            return;
        }
        if (MinecraftVanish.hideAnnouncement(((PlayerList) (Object) this).getServer(), message)) {
            callback.cancel();
            return;
        }
        if (!BackendLink.configured()) {
            if (MinecraftVanish.suppressed(message)) {
                callback.cancel();
            }
            return;
        }
        String key = translated.getKey();
        if (key.equals("multiplayer.player.joined")
                || key.equals("multiplayer.player.joined.renamed")
                || key.equals("multiplayer.player.left")) {
            callback.cancel();
        }
    }
}
