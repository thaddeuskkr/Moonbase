package dev.tkkr.moonbase.minecraft.commandmixin;

import dev.tkkr.moonbase.minecraft.SourceParseContext;
import net.minecraft.commands.ParseContext;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Attaches the player's command source to the parse context of a command packet. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class PlayerCommandMixin {
    @Redirect(method = "parseCommand", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/commands/ParseContext;of(Lnet/minecraft/server/level/ServerPlayer;)Lnet/minecraft/commands/ParseContext;"))
    private ParseContext moonbase$source(ServerPlayer player) {
        return new SourceParseContext(ParseContext.of(player), player.createCommandSourceStack());
    }
}
