package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(PlayerList.class)
abstract class VanishSoundMixin {
    /**
     * Keeps a vanished player's sounds and level effects from players who cannot see them. Vanilla sends every
     * positional sound and level event through here, naming the player who made it, if any, as {@code except}.
     */
    @Redirect(method = "broadcast", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private void moonbase$hideVanishedSound(ServerGamePacketListenerImpl connection, Packet<?> packet,
            Player except, double x, double y, double z, double range, ResourceKey<Level> dimension, Packet<?> sent) {
        if (MinecraftVanish.hearsBroadcast(connection.player, except)) {
            connection.send(packet);
        }
    }
}
