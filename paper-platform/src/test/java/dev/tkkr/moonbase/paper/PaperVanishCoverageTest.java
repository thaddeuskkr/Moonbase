package dev.tkkr.moonbase.paper;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import org.bukkit.World;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaperVanishCoverageTest {
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
    private final Set<UUID> vanished = ConcurrentHashMap.newKeySet();
    private final java.util.Map<Player, AttributeInstance> ranges = new java.util.HashMap<>();
    private final PaperVanishCoverage coverage;

    PaperVanishCoverageTest() {
        coverage = new PaperVanishCoverage(vanished, pending, ranges::get);
    }

    @Test
    void vanishingClearsMobTargetsIgnoresSleepAndRefreshesTheLocatorBar() {
        Player player = player();
        Mob hunter = mock(Mob.class);
        Mob idle = mock(Mob.class);
        when(hunter.getTarget()).thenReturn(player);
        World world = mock(World.class);
        when(player.getWorld()).thenReturn(world);
        when(world.getEntitiesByClass(Mob.class)).thenReturn(List.of(hunter, idle));
        AttributeInstance range = mock(AttributeInstance.class);
        when(range.getValue()).thenReturn(60_000_000.0);
        ranges.put(player, range);

        vanished.add(player.getUniqueId());
        coverage.changed(player, true);
        verify(hunter).setTarget(null);
        verify(idle, never()).setTarget(null);
        verify(player).setSleepingIgnored(true);
        verify(range).addTransientModifier(any(AttributeModifier.class));

        when(player.isSleepingIgnored()).thenReturn(true);
        vanished.remove(player.getUniqueId());
        coverage.changed(player, false);
        verify(player).setSleepingIgnored(false);
    }

    @Test
    void unvanishingKeepsASleepingIgnoredFlagAnotherPluginSet() {
        Player player = player();
        when(player.isSleepingIgnored()).thenReturn(true);
        when(player.getWorld()).thenReturn(mock(World.class));

        coverage.changed(player, true);
        coverage.changed(player, false);
        verify(player, never()).setSleepingIgnored(false);
    }

    @Test
    void mobsCannotTargetVanishedPlayers() {
        Player hidden = player();
        Player visible = player();
        vanished.add(hidden.getUniqueId());

        var atHidden = new EntityTargetLivingEntityEvent(mock(Mob.class), hidden, EntityTargetEvent.TargetReason.CLOSEST_PLAYER);
        var atVisible = new EntityTargetLivingEntityEvent(mock(Mob.class), visible, EntityTargetEvent.TargetReason.CLOSEST_PLAYER);
        coverage.ignoreVanishedTarget(atHidden);
        coverage.ignoreVanishedTarget(atVisible);
        assertTrue(atHidden.isCancelled());
        assertFalse(atVisible.isCancelled());
    }

    @Test
    void hiddenVictimHasNoAnnouncementOrDeathScreenReason() {
        Player victim = player();
        var event = mock(PlayerDeathEvent.class);
        when(event.getEntity()).thenReturn(victim);
        vanished.add(victim.getUniqueId());
        coverage.hideVanishedDeath(event);
        verify(event).deathMessage(null);
        verify(event).deathScreenMessageOverride(Component.empty());
    }

    @Test
    void hiddenAttackerIsRemovedFromBothDeathMessages() {
        Player victim = player();
        Player killer = player();
        var event = mock(PlayerDeathEvent.class);
        when(event.getEntity()).thenReturn(victim);
        when(victim.getKiller()).thenReturn(killer);
        when(victim.displayName()).thenReturn(Component.text("Alex"));
        var original = Component.translatable("death.fell.assist.item", victim.displayName(),
                Component.text("Hidden"), Component.text("Weapon"));
        when(event.deathMessage()).thenReturn(original);
        when(event.deathScreenMessageOverride()).thenReturn(original);
        pending.add(killer.getUniqueId());
        coverage.hideVanishedDeath(event);
        var safe = Component.translatable("death.fell.accident.generic", victim.displayName());
        verify(event).deathMessage(safe);
        verify(event).deathScreenMessageOverride(safe);
    }

    @Test
    void aHiddenAttackerIsNotNamedByAnItemOrAnEnvironmentalCause() {
        Player victim = player();
        Player killer = player();
        vanished.add(killer.getUniqueId());
        when(victim.getKiller()).thenReturn(killer);
        var name = Component.text("Alex");
        when(victim.displayName()).thenReturn(name);
        var cases = java.util.Map.of(
                "death.attack.drown.player", "death.attack.drown",
                "death.attack.onFire.item", "death.attack.onFire",
                "death.attack.explosion.player.item", "death.attack.explosion",
                "death.attack.player.item", "death.attack.generic",
                "death.attack.arrow.item", "death.attack.generic",
                "death.fell.finish.item", "death.fell.accident.generic");
        cases.forEach((original, expected) -> {
            var event = mock(PlayerDeathEvent.class);
            when(event.getEntity()).thenReturn(victim);
            when(event.deathMessage()).thenReturn(Component.translatable(original, name,
                    Component.text("Hidden"), Component.text("Named item")));
            coverage.hideVanishedDeath(event);
            verify(event).deathMessage(Component.translatable(expected, name));
        });
    }

    @Test
    void customDeathDeliveryPreservesVanillaTeamVisibility() {
        Player victim = player();
        Player teammate = player();
        Player outsider = player();
        when(teammate.getName()).thenReturn("Team");
        when(outsider.getName()).thenReturn("Other");
        var team = mock(org.bukkit.scoreboard.Team.class);
        when(team.hasEntry("Team")).thenReturn(true);
        var option = org.bukkit.scoreboard.Team.Option.DEATH_MESSAGE_VISIBILITY;
        when(team.getOption(option)).thenReturn(org.bukkit.scoreboard.Team.OptionStatus.FOR_OTHER_TEAMS);
        assertTrue(PaperVanishCoverage.deathVisible(team, victim, teammate));
        assertFalse(PaperVanishCoverage.deathVisible(team, victim, outsider));
        when(team.getOption(option)).thenReturn(org.bukkit.scoreboard.Team.OptionStatus.FOR_OWN_TEAM);
        assertFalse(PaperVanishCoverage.deathVisible(team, victim, teammate));
        assertTrue(PaperVanishCoverage.deathVisible(team, victim, outsider));
        when(team.getOption(option)).thenReturn(org.bukkit.scoreboard.Team.OptionStatus.NEVER);
        assertFalse(PaperVanishCoverage.deathVisible(team, victim, outsider));
    }

    @Test
    void serverListLeavesVanishedAndPendingPlayersOut() {
        UUID hidden = UUID.randomUUID();
        UUID shown = UUID.randomUUID();
        vanished.add(hidden);
        UUID arriving = UUID.randomUUID();
        pending.add(arriving);
        pending.add(hidden); // A proxy acknowledgement may briefly place a player in both sets.
        assertTrue(coverage.concealed(arriving));
        var listed = new ArrayList<>(List.of(new PaperServerListPingEvent.ListedPlayerInfo("Hidden", hidden),
                new PaperServerListPingEvent.ListedPlayerInfo("Arriving", arriving),
                new PaperServerListPingEvent.ListedPlayerInfo("Shown", shown)));
        var event = mock(PaperServerListPingEvent.class);
        when(event.getListedPlayers()).thenReturn(listed);
        when(event.getNumPlayers()).thenReturn(3);

        coverage.hideVanishedFromPing(event);
        assertEquals(List.of(new PaperServerListPingEvent.ListedPlayerInfo("Shown", shown)), listed);
        verify(event).setNumPlayers(1);
    }

    private static Player player() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        return player;
    }
}
