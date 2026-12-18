package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerCommonPacketListenerImpl.class)
abstract class DialogClickMixin {
    // Vanilla has already moved the packet onto the server thread here. Ignore configuration connections.
    @Inject(method = "handleCustomClickAction", at = @At("RETURN"))
    private void moonbase$dialog(ServerboundCustomClickActionPacket packet, CallbackInfo callback) {
        if ((Object) this instanceof ServerGamePacketListenerImpl game && game.player.connection == game) {
            MinecraftUtilities.dialogClick(game.player, packet);
        }
    }
}
