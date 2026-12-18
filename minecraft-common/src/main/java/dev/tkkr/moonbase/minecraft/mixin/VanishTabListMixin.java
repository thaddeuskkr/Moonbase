package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;

@Mixin(PlayerList.class)
abstract class VanishTabListMixin {
    @Shadow @Final private MinecraftServer server;

    @Redirect(method = {"broadcastSystemToTeam", "broadcastSystemToAllExceptTeam"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;sendSystemMessage(Lnet/minecraft/network/chat/Component;)V"))
    private void moonbase$teamNotice(ServerPlayer viewer, net.minecraft.network.chat.Component message) {
        if (!(message.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text)
                || !text.getKey().startsWith("death.")
                || dev.tkkr.moonbase.minecraft.MinecraftUtilities.receives(viewer, "deaths")) {
            viewer.sendSystemMessage(message);
        }
    }

    /** Vanishes a player who joins vanished before vanilla announces them or sends their tab-list entry. */
    @Inject(method = "placeNewPlayer", at = @At("HEAD"))
    private void moonbase$joinVanished(Connection connection, ServerPlayer player, CommonListenerCookie cookie,
            CallbackInfo callback) {
        MinecraftVanish.joining(player);
    }

    @Redirect(
            method = "placeNewPlayer",
            at = @At(value = "INVOKE", ordinal = 0, target =
                    "Lnet/minecraft/network/protocol/game/ClientboundPlayerInfoUpdatePacket;createPlayerInitializing(Ljava/util/Collection;)Lnet/minecraft/network/protocol/game/ClientboundPlayerInfoUpdatePacket;")
    )
    private ClientboundPlayerInfoUpdatePacket moonbase$initialTabList(Collection<ServerPlayer> players,
            Connection connection, ServerPlayer viewer, CommonListenerCookie cookie) {
        return ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(MinecraftVanish.visiblePlayers(viewer, players));
    }

    /** Keeps a player who joins vanished out of other players' tab lists. */
    @Redirect(
            method = "placeNewPlayer",
            at = @At(value = "INVOKE", ordinal = 0, target =
                    "Lnet/minecraft/server/players/PlayerList;broadcastAll(Lnet/minecraft/network/protocol/Packet;)V")
    )
    private void moonbase$announceTabEntry(PlayerList list, Packet<?> packet,
            Connection connection, ServerPlayer player, CommonListenerCookie cookie) {
        MinecraftVanish.broadcastJoin(server, player, packet);
    }
}
