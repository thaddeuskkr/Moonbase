package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.minecraft.mixin.ChunkMapAccessor;
import dev.tkkr.moonbase.utility.UtilityCommands;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class MinecraftVanish {
    private static final String JOINED = "multiplayer.player.joined";
    private static final String JOINED_RENAMED = "multiplayer.player.joined.renamed";
    private static final String LEFT = "multiplayer.player.left";
    /** Prefix of vanilla's task, goal, and challenge advancement announcements. */
    private static final String ADVANCEMENT = "chat.type.advancement.";
    private static final Set<UUID> HIDDEN = new HashSet<>();
    /**
     * Vanished players who disconnected before vanilla announced it. Some loaders report the disconnect first, so the
     * leave message still has to be recognised as theirs.
     */
    private static final Set<UUID> LEAVING = new HashSet<>();
    /**
     * Players on a linked server who arrived before the proxy said whether they are vanished. Other players cannot
     * see them until it does, so a vanished player never shows up for a moment.
     */
    private static final Set<UUID> PENDING = new HashSet<>();
    /** How long an arriving player waits for the proxy before being shown anyway. */
    private static final long PENDING_MILLIS = 5_000;

    private MinecraftVanish() {
    }

    /** Toggles vanish for a standalone player and shows other players the vanilla leave or join message. */
    public static boolean toggle(ServerPlayer player) {
        boolean hidden = !HIDDEN.contains(player.getUUID());
        setVanished(player, hidden);
        announce(player, Component.translatable(hidden ? LEFT : JOINED, player.getDisplayName())
                .withStyle(ChatFormatting.YELLOW));
        return hidden;
    }

    /** Sets whether the player is vanished, which also settles an arriving player the proxy has now described. */
    public static void setVanished(ServerPlayer player, boolean hidden) {
        boolean arrived = PENDING.remove(player.getUUID());
        boolean changed = hidden ? HIDDEN.add(player.getUUID()) : HIDDEN.remove(player.getUUID());
        if (!changed && !arrived) {
            return;
        }
        for (ServerPlayer viewer : player.level().getServer().getPlayerList().getPlayers()) {
            if (viewer == player) {
                continue;
            }
            if (!canSee(viewer, player)) {
                viewer.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(player.getUUID())));
            } else if (!hidden || arrived) {
                viewer.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(player)));
            }
        }
        refreshTracking(player);
    }

    /**
     * Shows or hides the player's entity to everyone now. Vanilla mostly rechecks who sees an entity for players who
     * move, so a player standing still would otherwise keep the old view.
     */
    private static void refreshTracking(ServerPlayer player) {
        var source = player.level().getChunkSource();
        if (source == null) {
            return;
        }
        Object tracked = ((ChunkMapAccessor) source.chunkMap).moonbase$entityMap().get(player.getId());
        if (tracked instanceof VanishTracker tracker) {
            tracker.moonbase$updatePlayers(player.level().players());
        }
    }

    /**
     * Runs as vanilla starts placing a joining player, before it announces them. A standalone player with
     * {@link UtilityCommands#VANISH_JOIN} joins vanished.
     */
    public static void joining(ServerPlayer player) {
        UUID id = player.getUUID();
        LEAVING.remove(id);
        PENDING.remove(id);
        if (MinecraftUtilities.holdsArrivals()) {
            hold(player);
        } else if (MinecraftUtilities.joinsVanished()
                && MinecraftUtilities.checkPermission(player, UtilityCommands.VANISH_JOIN, false)) {
            HIDDEN.add(id);
        }
    }

    /**
     * Hides an arriving player from everyone until {@link #setVanished} says whether they are vanished, or until
     * {@link #PENDING_MILLIS} pass without an answer from the proxy.
     */
    public static void hold(ServerPlayer player) {
        UUID id = player.getUUID();
        PENDING.add(id);
        MinecraftServer server = player.level().getServer();
        MinecraftUtilities.later(PENDING_MILLIS, () -> {
            // The proxy did not answer. Show the player rather than keep them hidden indefinitely.
            if (PENDING.contains(id) && server.getPlayerList().getPlayer(id) == player) {
                setVanished(player, HIDDEN.contains(id));
            }
        });
    }

    public static boolean hidden(ServerPlayer player) {
        return HIDDEN.contains(player.getUUID());
    }

    /** Sends a joining player's tab-list entry only to players who can see them. */
    public static void broadcastJoin(MinecraftServer server, ServerPlayer player, Packet<?> packet) {
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            if (canSee(viewer, player)) {
                viewer.connection.send(packet);
            }
        }
    }

    /**
     * Reports whether a vanilla join or leave message is about a vanished player and should not be broadcast. The
     * player's display name carries their UUID as its insertion text.
     */
    public static boolean suppressed(Component message) {
        if (!(message.getContents() instanceof TranslatableContents text)) {
            return false;
        }
        UUID id = subject(text);
        if (id == null) {
            return false;
        }
        return switch (text.getKey()) {
            case JOINED, JOINED_RENAMED -> HIDDEN.contains(id);
            case LEFT -> HIDDEN.contains(id) || LEAVING.remove(id);
            default -> false;
        };
    }

    /**
     * Takes over a vanilla advancement announcement about a vanished player, showing it only to the console and to
     * players who can see them. Returns whether vanilla's broadcast should be cancelled.
     */
    public static boolean hideAdvancement(MinecraftServer server, Component message) {
        if (HIDDEN.isEmpty() || !(message.getContents() instanceof TranslatableContents text)
                || !text.getKey().startsWith(ADVANCEMENT)) {
            return false;
        }
        UUID id = subject(text);
        if (id == null || !HIDDEN.contains(id)) {
            return false;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        server.sendSystemMessage(message);
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            if (player == null ? MinecraftUtilities.checkPermission(viewer, UtilityCommands.VANISH_SEE, false)
                    : canSee(viewer, player)) {
                viewer.sendSystemMessage(message);
            }
        }
        return true;
    }

    /** The UUID of the player a vanilla message is about, read from the insertion text of its first argument. */
    private static UUID subject(TranslatableContents text) {
        if (text.getArgs().length == 0 || !(text.getArgs()[0] instanceof Component name)
                || name.getStyle().getInsertion() == null) {
            return null;
        }
        try {
            return UUID.fromString(name.getStyle().getInsertion());
        } catch (IllegalArgumentException notPlayer) {
            return null;
        }
    }

    public static Collection<ServerPlayer> visiblePlayers(ServerPlayer viewer, Collection<ServerPlayer> players) {
        if (HIDDEN.isEmpty() && PENDING.isEmpty()) {
            return players;
        }
        return players.stream().filter(player -> canSee(viewer, player)).toList();
    }

    public static void disconnected(ServerPlayer player) {
        PENDING.remove(player.getUUID());
        if (HIDDEN.remove(player.getUUID())) {
            LEAVING.add(player.getUUID());
        }
    }

    public static boolean canSee(ServerPlayer viewer, ServerPlayer target) {
        if (viewer == target) {
            return true;
        }
        if (PENDING.contains(target.getUUID())) {
            return false;
        }
        return !HIDDEN.contains(target.getUUID())
                || MinecraftUtilities.checkPermission(viewer, UtilityCommands.VANISH_SEE, false);
    }

    /** Shows {@code message} to the console and every other player, as vanilla shows join and leave messages. */
    private static void announce(ServerPlayer player, Component message) {
        MinecraftServer server = player.level().getServer();
        server.sendSystemMessage(message);
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            if (viewer != player) {
                viewer.sendSystemMessage(message);
            }
        }
    }
}
