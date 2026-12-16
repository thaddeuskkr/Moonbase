package dev.tkkr.moonbase.paper;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.scoreboard.Team;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Function;

/**
 * Hides vanished players from what Paper's {@code hidePlayer} does not cover: death messages, the sleeping count,
 * the server list, and mob targeting. Paper already leaves hidden players out of vanilla {@code /list}, the locator
 * bar, and Plasmo Voice, so this only refreshes the locator bar when visibility changes.
 */
final class PaperVanishCoverage implements Listener {
    private static final NamespacedKey REFRESH = new NamespacedKey("moonbase", "vanish_refresh");
    private final Set<UUID> hidden;
    private final Set<UUID> pending;
    private final BiPredicate<Player, Player> canSee;
    private final Function<Player, AttributeInstance> transmitRange;
    /** Players whose sleeping-ignored flag Moonbase set, so unvanishing does not clear one another plugin set. */
    private final Set<UUID> sleepIgnored = ConcurrentHashMap.newKeySet();

    /** {@code vanished} is the live, concurrent set of vanished players, which the ping event reads off-thread. */
    PaperVanishCoverage(Set<UUID> vanished, Set<UUID> pending, BiPredicate<Player, Player> canSee) {
        this(vanished, pending, canSee, player -> player.getAttribute(Attribute.WAYPOINT_TRANSMIT_RANGE));
    }

    /** {@code transmitRange} looks up the waypoint attribute, whose registry exists only on a running server. */
    PaperVanishCoverage(Set<UUID> vanished, Set<UUID> pending, BiPredicate<Player, Player> canSee,
                        Function<Player, AttributeInstance> transmitRange) {
        this.transmitRange = transmitRange;
        this.hidden = vanished;
        this.pending = pending;
        this.canSee = canSee;
    }

    /** Applies a vanish change to the sleeping count, mob targets, and the locator bar. */
    void changed(Player player, boolean hidden) {
        if (hidden) {
            if (!player.isSleepingIgnored()) {
                player.setSleepingIgnored(true);
                sleepIgnored.add(player.getUniqueId());
            }
            for (Mob mob : player.getWorld().getEntitiesByClass(Mob.class)) {
                if (player.equals(mob.getTarget())) {
                    mob.setTarget(null);
                }
            }
        } else if (sleepIgnored.remove(player.getUniqueId())) {
            player.setSleepingIgnored(false);
        }
        refreshWaypoint(player);
    }

    /** Forgets a player who left; the sleeping-ignored flag does not outlive the connection. */
    void quit(Player player) {
        sleepIgnored.remove(player.getUniqueId());
    }

    /**
     * Rebuilds every player's locator-bar connection to {@code player}. Paper checks visibility only when a
     * connection is made or either player moves, so without this a hidden player would stay on the bar while both
     * stand still. Changing a modifier makes the server track the player's waypoint again, which reconnects everyone
     * who can see them and drops everyone who cannot.
     */
    void refreshWaypoint(Player player) {
        AttributeInstance range = transmitRange.apply(player);
        if (range == null || range.getValue() <= 0) {
            return;
        }
        range.addTransientModifier(new AttributeModifier(REFRESH, 0, AttributeModifier.Operation.ADD_NUMBER));
        range.removeModifier(REFRESH);
    }

    /**
     * Shows a death message that names a vanished player only to players who can see every vanished player it names,
     * following the team's death message visibility as vanilla does. The vanished player still sees it on their
     * death screen.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void hideVanishedDeath(PlayerDeathEvent event) {
        Component message = event.deathMessage();
        Player player = event.getEntity();
        if (message == null || !event.getShowDeathMessages()) {
            return;
        }
        Set<UUID> named = hiddenNamed(player, message);
        if (named.isEmpty()) {
            return;
        }
        if (event.deathScreenMessageOverride() == null) {
            event.deathScreenMessageOverride(message);
        }
        event.deathMessage(null);
        Team team = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(player.getName());
        Team.OptionStatus visibility = team == null ? Team.OptionStatus.ALWAYS
                : team.getOption(Team.Option.DEATH_MESSAGE_VISIBILITY);
        if (visibility == Team.OptionStatus.NEVER) {
            return;
        }
        if (visibility == Team.OptionStatus.ALWAYS) {
            Bukkit.getConsoleSender().sendMessage(message);
        }
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            boolean teammate = team != null && team.hasEntry(viewer.getName());
            if (receivesDeath(visibility, teammate, viewer.equals(player)) && canSeeAll(viewer, named)) {
                viewer.sendMessage(message);
            }
        }
    }

    // CraftTeam maps FOR_OTHER_TEAMS to HIDE_FOR_OTHER_TEAMS and FOR_OWN_TEAM to HIDE_FOR_OWN_TEAM.
    static boolean receivesDeath(Team.OptionStatus visibility, boolean teammate, boolean victim) {
        return switch (visibility) {
            case FOR_OTHER_TEAMS -> teammate && !victim;
            case FOR_OWN_TEAM -> !teammate;
            case ALWAYS -> true;
            case NEVER -> false;
        };
    }

    boolean concealed(UUID id) {
        return pending.contains(id) || hidden.contains(id);
    }

    /** The vanished players a death message names: the player who died, and any player in its arguments. */
    private Set<UUID> hiddenNamed(Player player, Component message) {
        Set<UUID> named = new HashSet<>();
        if (concealed(player.getUniqueId())) {
            named.add(player.getUniqueId());
        }
        if (message instanceof TranslatableComponent translatable) {
            for (var argument : translatable.arguments()) {
                if (argument.value() instanceof Component name
                        && name.hoverEvent() != null && name.hoverEvent().value() instanceof HoverEvent.ShowEntity entity
                        && concealed(entity.id())) {
                    named.add(entity.id());
                }
            }
        }
        return named;
    }

    private boolean canSeeAll(Player viewer, Set<UUID> hidden) {
        for (UUID id : hidden) {
            Player target = Bukkit.getPlayer(id);
            if (target == null || !canSee.test(viewer, target)) {
                return false;
            }
        }
        return true;
    }

    /** Leaves vanished players out of the server list's player count and sample. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void hideVanishedFromPing(PaperServerListPingEvent event) {
        // The ping may arrive off the main thread, so it reads only the concurrent set, which holds online players.
        if (pending.isEmpty() && hidden.isEmpty()) {
            return;
        }
        Set<UUID> excluded = new HashSet<>(pending);
        excluded.addAll(hidden);
        event.getListedPlayers().removeIf(listed -> excluded.contains(listed.id()));
        event.setNumPlayers(Math.max(0, event.getNumPlayers() - excluded.size()));
    }

    /** Stops mobs from targeting a vanished player, as they ignore creative and spectator players. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void ignoreVanishedTarget(EntityTargetLivingEntityEvent event) {
        if (event.getTarget() instanceof Player player && concealed(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }
}
