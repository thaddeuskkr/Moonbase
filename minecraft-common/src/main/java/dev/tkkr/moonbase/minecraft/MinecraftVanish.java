package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.minecraft.mixin.ChunkMapAccessor;
import dev.tkkr.moonbase.utility.UtilityCommands;
import dev.tkkr.moonbase.utility.DeathMessages;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class MinecraftVanish {
    private static final String JOINED = "multiplayer.player.joined";
    private static final String JOINED_RENAMED = "multiplayer.player.joined.renamed";
    private static final String LEFT = "multiplayer.player.left";
    /** Prefix of vanilla's task, goal, and challenge advancement announcements. */
    private static final String ADVANCEMENT = "chat.type.advancement.";
    /** Prefix of vanilla's death messages. */
    private static final String DEATH = "death.";
    private static final Set<UUID> AFK = new HashSet<>();
    /** Concurrent because Plasmo Voice checks visibility from its network threads. */
    private static final Set<UUID> HIDDEN = ConcurrentHashMap.newKeySet();
    /**
     * Vanished players who disconnected before vanilla announced it. Some loaders report the disconnect first, so the
     * leave message still has to be recognised as theirs.
     */
    private static final Set<UUID> LEAVING = ConcurrentHashMap.newKeySet();
    /**
     * Players on a linked server who arrived before the proxy said whether they are vanished. Other players cannot
     * see them until it does, so a vanished player never shows up for a moment.
     */
    private static final Set<UUID> PENDING = ConcurrentHashMap.newKeySet();
    /**
     * How many container openings each vanished player skipped counting, so the matching closes are skipped too. A
     * double chest opens and closes both halves.
     */
    private static final Map<UUID, Integer> SILENT_OPENERS = new ConcurrentHashMap<>();
    /**
     * The player whose tick or action the server thread is running, to whom sounds vanilla plays without a source are
     * attributed. Only the server thread reads or writes it.
     */
    private static ServerPlayer acting;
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
        boolean changed = hidden ? HIDDEN.add(player.getUUID()) : HIDDEN.remove(player.getUUID());
        boolean arrived = PENDING.remove(player.getUUID());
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
        player.level().updateSleepingPlayerList();
        refreshTracking(player);
        refreshWaypoint(player);
        PlasmoVoiceVanish.changed(player, hidden);
    }

    /** Rebuilds every player's locator-bar connection to {@code player}, which drops or restores their marker. */
    private static void refreshWaypoint(ServerPlayer player) {
        var waypoints = player.level().getWaypointManager();
        // remakeConnections connects any transmitter it is given, so only remake one the level already tracks.
        if (waypoints != null && waypoints.transmitters().contains(player)) {
            waypoints.remakeConnections(player);
        }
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

    /** Pending arrivals are concealed until the proxy confirms their actual vanish state. */
    public static boolean concealed(UUID id) {
        return PENDING.contains(id) || HIDDEN.contains(id);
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
     * player's display name carries their UUID in its hover event.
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
     * Restrict hidden advancements to authorized viewers. Drop any unsanitized death broadcast that
     * bypassed the normal death path.
     */
    public static boolean hideAnnouncement(MinecraftServer server, Component message) {
        if (!(message.getContents() instanceof TranslatableContents text)) {
            return false;
        }
        String key = text.getKey();
        String notice = switch (key) {
            case JOINED, JOINED_RENAMED -> "joins";
            case LEFT -> "leaves";
            default -> key.startsWith(DEATH) ? "deaths" : key.startsWith(ADVANCEMENT) ? "advancements" : null;
        };
        if (notice == null) {
            return false;
        }
        Set<UUID> notified = Set.of();
        if (notice.equals("joins") || notice.equals("leaves")) {
            if (dev.tkkr.moonbase.link.BackendLink.configured()) {
                return false;
            }
            if (suppressed(message)) {
                return true;
            }
            UUID id = subject(text);
            if (id != null && text.getArgs()[0] instanceof Component display) {
                String name = display.getStyle().getInsertion();
                notified = MinecraftUtilities.friendPresence(id, name == null ? display.getString() : name, notice.equals("joins"));
            }
        }
        Set<UUID> named = hiddenNamed(message);
        if (named.isEmpty() && notice.equals("advancements")) {
            UUID id = subject(text);
            if (id != null) {
                MinecraftUtilities.publicAdvancement(server.getPlayerList().getPlayer(id), message);
            }
        }
        if (!named.isEmpty() && notice.equals("deaths")) {
            return true;
        }
        if (notified.isEmpty() && named.isEmpty() && server.getPlayerList().getPlayers().stream().allMatch(p -> MinecraftUtilities.receives(p, notice))) {
            return false;
        }
        server.sendSystemMessage(message);
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            if (!notified.contains(viewer.getUUID()) && MinecraftUtilities.receives(viewer, notice) && canSeeAll(server, viewer, named)) {
                viewer.sendSystemMessage(message);
            }
        }
        return true;
    }

    /** Replace the reason before vanilla uses it for the death screen, team chat or public announcement. */
    public static Component deathMessage(ServerPlayer victim, Component message) {
        if (HIDDEN.isEmpty() && PENDING.isEmpty()) {
            return message;
        }
        if (concealed(victim.getUUID())) {
            return Component.empty();
        }
        if (hiddenNamed(message).isEmpty()
                && !(victim.getKillCredit() instanceof ServerPlayer killer && concealed(killer.getUUID()))) {
            return message;
        }
        String key = message.getContents() instanceof TranslatableContents text ? text.getKey() : "";
        return Component.translatable(DeathMessages.withoutAttacker(key), victim.getDisplayName());
    }

    /** The vanished players an advancement announcement or death message names, through its arguments. */
    static Set<UUID> hiddenNamed(Component message) {
        if ((PENDING.isEmpty() && HIDDEN.isEmpty()) || !(message.getContents() instanceof TranslatableContents text)
                || !(text.getKey().startsWith(ADVANCEMENT) || text.getKey().startsWith(DEATH))) {
            return Set.of();
        }
        Set<UUID> named = new HashSet<>();
        for (Object argument : text.getArgs()) {
            UUID id = argument instanceof Component name ? entityId(name) : null;
            if (id != null && concealed(id)) {
                named.add(id);
            }
        }
        return named;
    }

    private static boolean canSeeAll(MinecraftServer server, ServerPlayer viewer, Set<UUID> hidden) {
        for (UUID id : hidden) {
            ServerPlayer target = server.getPlayerList().getPlayer(id);
            if (target == null ? !MinecraftUtilities.checkPermission(viewer, UtilityCommands.VANISH_SEE, false)
                    : !canSee(viewer, target)) {
                return false;
            }
        }
        return true;
    }

    /** The UUID of the player a vanilla message is about, read from the hover event of its first argument. */
    private static UUID subject(TranslatableContents text) {
        return text.getArgs().length > 0 && text.getArgs()[0] instanceof Component name ? entityId(name) : null;
    }

    /**
     * The UUID of the entity a display name shows when hovered, or null for any other component. A player's display
     * name carries their name as its insertion text, so the hover event is the only place that holds the UUID.
     */
    private static UUID entityId(Component name) {
        return name.getStyle().getHoverEvent() instanceof HoverEvent.ShowEntity show ? show.entity().uuid : null;
    }

    public static Collection<ServerPlayer> visiblePlayers(ServerPlayer viewer, Collection<ServerPlayer> players) {
        if (HIDDEN.isEmpty() && PENDING.isEmpty()) {
            return players;
        }
        return players.stream().filter(player -> canSee(viewer, player)).toList();
    }

    /** The players who are not vanished, for counts and lists that everyone sees. */
    public static List<ServerPlayer> unvanished(List<ServerPlayer> players) {
        if (PENDING.isEmpty() && HIDDEN.isEmpty()) {
            return players;
        }
        return players.stream().filter(player -> !concealed(player.getUUID())).toList();
    }

    public static void afkChanged(ServerPlayer player, boolean away) {
        if (away) AFK.add(player.getUUID());
        else AFK.remove(player.getUUID());
        player.level().updateSleepingPlayerList();
    }

    /** Keep the all-vanished fallback, but never include AFK players in either sleep check. */
    public static List<ServerPlayer> sleepers(List<ServerPlayer> players) {
        List<ServerPlayer> visible = unvanished(players);
        List<ServerPlayer> eligible = visible.isEmpty() ? players : visible;
        return AFK.isEmpty() ? eligible : eligible.stream().filter(player -> !AFK.contains(player.getUUID())).toList();
    }

    /** Marks the player whose tick or action is running, or clears the mark with null. */
    public static void acting(ServerPlayer player) {
        acting = player;
    }

    /**
     * Reports whether {@code viewer} should receive a sound or level effect that vanilla broadcasts around a position.
     * Its source is the player vanilla names as {@code except}, or else the player whose tick or action is running.
     */
    public static boolean hearsBroadcast(ServerPlayer viewer, Player except) {
        if (HIDDEN.isEmpty() && PENDING.isEmpty()) {
            return true;
        }
        ServerPlayer source = except instanceof ServerPlayer player ? player : acting;
        return source == null || canSee(viewer, source);
    }

    /**
     * Reports whether a vanished player opening a container should go uncounted, and remembers that they did, so the
     * matching close is skipped even if they reappear in between.
     */
    public static boolean opensSilently(Entity entity) {
        if (entity instanceof ServerPlayer player && concealed(player.getUUID())) {
            SILENT_OPENERS.merge(player.getUUID(), 1, Integer::sum);
            return true;
        }
        return false;
    }

    /** Reports whether a closing container was opened silently, and forgets one silent opening if so. */
    public static boolean closesSilently(Entity entity) {
        if (!(entity instanceof ServerPlayer player)) {
            return false;
        }
        boolean[] silent = {false};
        SILENT_OPENERS.computeIfPresent(player.getUUID(), (id, count) -> {
            silent[0] = true;
            return count > 1 ? count - 1 : null;
        });
        return silent[0];
    }

    /** Reports whether a player has a container open without being counted as its opener. */
    public static boolean openedSilently(Entity entity) {
        return entity instanceof ServerPlayer player && SILENT_OPENERS.containsKey(player.getUUID());
    }

    /** A removed block may skip stopOpen for one or both halves. No opening survives its menu. */
    public static void menuClosed(ServerPlayer player) {
        SILENT_OPENERS.remove(player.getUUID());
    }

    public static void disconnected(ServerPlayer player) {
        menuClosed(player);
        if (acting == player) {
            acting = null;
        }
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
        boolean joined = message.getContents() instanceof TranslatableContents t && t.getKey().equals(JOINED);
        var notified = MinecraftUtilities.friendPresence(player.getUUID(), player.getGameProfile().name(), joined);
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            if (viewer != player && !notified.contains(viewer.getUUID()) && MinecraftUtilities.receives(viewer, joined ? "joins" : "leaves")) {
                viewer.sendSystemMessage(message);
            }
        }
    }
}
