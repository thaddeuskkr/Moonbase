package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Sends team-restricted death messages that name a vanished player only to the players who can see them. Death
 * messages for everyone go through {@code broadcastSystemMessage}, which the loader hooks already filter.
 */
@Mixin(ServerPlayer.class)
abstract class VanishDeathMixin {
    @Redirect(method = "die", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/players/PlayerList;broadcastSystemToTeam(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/network/chat/Component;)V"))
    private void moonbase$teamDeath(PlayerList list, Player player, Component message) {
        MinecraftVanish.broadcastToTeam(list, player, message, true);
    }

    @Redirect(method = "die", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/players/PlayerList;broadcastSystemToAllExceptTeam(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/network/chat/Component;)V"))
    private void moonbase$otherTeamsDeath(PlayerList list, Player player, Component message) {
        MinecraftVanish.broadcastToTeam(list, player, message, false);
    }
}
