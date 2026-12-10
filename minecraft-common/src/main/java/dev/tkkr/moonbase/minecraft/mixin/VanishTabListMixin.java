package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Collection;

@Mixin(PlayerList.class)
abstract class VanishTabListMixin {
    @Redirect(
            method = "placeNewPlayer",
            at = @At(value = "INVOKE", ordinal = 0, target =
                    "Lnet/minecraft/network/protocol/game/ClientboundPlayerInfoUpdatePacket;createPlayerInitializing(Ljava/util/Collection;)Lnet/minecraft/network/protocol/game/ClientboundPlayerInfoUpdatePacket;")
    )
    private ClientboundPlayerInfoUpdatePacket moonbase$initialTabList(Collection<ServerPlayer> players,
            Connection connection, ServerPlayer viewer, CommonListenerCookie cookie) {
        return ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(MinecraftVanish.visiblePlayers(viewer, players));
    }
}
