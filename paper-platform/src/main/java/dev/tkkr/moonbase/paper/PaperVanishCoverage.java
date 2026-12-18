package dev.tkkr.moonbase.paper;

import dev.tkkr.moonbase.utility.DeathMessages;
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
    private final Function<Player, AttributeInstance> transmitRange;
    /** Players whose sleeping-ignored flag Moonbase set, so unvanishing does not clear one another plugin set. */
    private final Set<UUID> sleepIgnored = ConcurrentHashMap.newKeySet();

    /** {@code vanished} is the live, concurrent set of vanished players, which the ping event reads off-thread. */
    PaperVanishCoverage(Set<UUID> vanished, Set<UUID> pending) {
        this(vanished, pending, player -> player.getAttribute(Attribute.WAYPOINT_TRANSMIT_RANGE));
    }

    /** {@code transmitRange} looks up the waypoint attribute, whose registry exists only on a running server. */
    PaperVanishCoverage(Set<UUID> vanished, Set<UUID> pending,
                        Function<Player, AttributeInstance> transmitRange) {
        this.transmitRange = transmitRange;
        this.hidden = vanished;
        this.pending = pending;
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

    /** Let Paper handle team visibility after replacing both the announcement and the private death reason. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void hideVanishedDeath(PlayerDeathEvent event) {
        if (hidden.isEmpty() && pending.isEmpty()) {
            return;
        }
        Player victim = event.getEntity();
        if (concealed(victim.getUniqueId())) {
            event.deathMessage(null);
            event.deathScreenMessageOverride(Component.empty());
            return;
        }
        Component message = event.deathMessage();
        Component screen = event.deathScreenMessageOverride();
        Player killer = victim.getKiller();
        if ((killer != null && concealed(killer.getUniqueId())) || namesHidden(message) || namesHidden(screen)) {
            Component original = message != null ? message : screen;
            String key = original instanceof TranslatableComponent text ? text.key() : "";
            Component safe = Component.translatable(DeathMessages.withoutAttacker(key), victim.displayName());
            if (message != null && !message.equals(Component.empty())) {
                event.deathMessage(safe);
            }
            if (screen != null && !screen.equals(Component.empty())) {
                event.deathScreenMessageOverride(safe);
            }
        }
    }

    boolean concealed(UUID id) {
        return pending.contains(id) || hidden.contains(id);
    }

    static boolean deathVisible(Team team, Player victim, Player viewer) {
        // CraftTeam maps these by ordinal to vanilla HIDE_FOR_OTHER_TEAMS and HIDE_FOR_OWN_TEAM.
        return team == null || switch (team.getOption(Team.Option.DEATH_MESSAGE_VISIBILITY)) {
            case ALWAYS -> true;
            case NEVER -> false;
            case FOR_OTHER_TEAMS -> viewer != victim && team.hasEntry(viewer.getName());
            case FOR_OWN_TEAM -> !team.hasEntry(viewer.getName());
        };
    }

    boolean publicDeath(Player player, Component message) {
        if (concealed(player.getUniqueId()) || namesHidden(message)) {
            return false;
        }
        Team team = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(player.getName());
        return team == null || team.getOption(Team.Option.DEATH_MESSAGE_VISIBILITY) == Team.OptionStatus.ALWAYS;
    }

    private boolean namesHidden(Component message) {
        if (message == null) {
            return false;
        }
        if (message.hoverEvent() != null && message.hoverEvent().value() instanceof HoverEvent.ShowEntity entity
                && concealed(entity.id())) {
            return true;
        }
        if (message instanceof TranslatableComponent text) {
            for (var argument : text.arguments()) {
                if (argument.value() instanceof Component name && namesHidden(name)) {
                    return true;
                }
            }
        }
        return message.children().stream().anyMatch(this::namesHidden);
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
