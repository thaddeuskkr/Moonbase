package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import dev.tkkr.moonbase.minecraft.SignedInput;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Applies the proxy decision after vanilla has processed the original command signature, and refuses commands that
 * {@code command-restrictions} disables.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class SignedCommandMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "performSignedChatCommand", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/commands/Commands;performCommand(Lnet/minecraft/commands/CommandSourceStack;Lnet/minecraft/commands/ParseBox$Result;Ljava/lang/String;)V"),
            cancellable = true)
    private void moonbase$signed(ServerboundChatCommandSignedPacket packet, LastSeenMessages lastSeen, CallbackInfo callback) {
        if (SignedInput.apply(player, packet.command()) || MinecraftUtilities.refuseCommand(player, packet.command())) {
            callback.cancel();
        }
    }

    @Inject(method = "performUnsignedChatCommand", at = @At("HEAD"), cancellable = true)
    private void moonbase$unsigned(String command, CallbackInfo callback) {
        if (SignedInput.apply(player, command) || MinecraftUtilities.refuseCommand(player, command)) {
            callback.cancel();
        }
    }
}
