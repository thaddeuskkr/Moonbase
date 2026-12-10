package dev.tkkr.moonbase.minecraft;

import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class MinecraftVanish {
    private static final Set<UUID> HIDDEN = new HashSet<>();

    private MinecraftVanish() {
    }

    public static boolean toggle(ServerPlayer player) {
        boolean hidden = !HIDDEN.contains(player.getUUID());
        setVanished(player, hidden);
        return hidden;
    }

    public static void setVanished(ServerPlayer player, boolean hidden) {
        boolean changed = hidden ? HIDDEN.add(player.getUUID()) : HIDDEN.remove(player.getUUID());
        if (!changed) {
            return;
        }
        for (ServerPlayer viewer : player.level().getServer().getPlayerList().getPlayers()) {
            if (viewer == player) {
                continue;
            }
            if (!canSee(viewer, player)) {
                viewer.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(player.getUUID())));
            } else if (!hidden) {
                viewer.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(player)));
            }
        }
    }

    public static Collection<ServerPlayer> visiblePlayers(ServerPlayer viewer, Collection<ServerPlayer> players) {
        if (HIDDEN.isEmpty()) {
            return players;
        }
        return players.stream().filter(player -> canSee(viewer, player)).toList();
    }

    public static void disconnected(ServerPlayer player) {
        HIDDEN.remove(player.getUUID());
    }

    public static boolean canSee(ServerPlayer viewer, ServerPlayer target) {
        return viewer == target || !HIDDEN.contains(target.getUUID())
                || MinecraftUtilities.checkPermission(viewer, "moonbase.vanish.see", false);
    }
}
