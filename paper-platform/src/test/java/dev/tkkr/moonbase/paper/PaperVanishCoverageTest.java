package dev.tkkr.moonbase.paper;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import org.bukkit.World;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.scoreboard.Team;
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
        coverage = new PaperVanishCoverage(vanished, pending, (viewer, target) -> !vanished.contains(target.getUniqueId()),
                ranges::get);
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
    void teamRestrictionsMatchVanillaDeathDelivery() {
        assertTrue(PaperVanishCoverage.receivesDeath(Team.OptionStatus.FOR_OTHER_TEAMS, true, false));
        assertFalse(PaperVanishCoverage.receivesDeath(Team.OptionStatus.FOR_OTHER_TEAMS, true, true));
        assertFalse(PaperVanishCoverage.receivesDeath(Team.OptionStatus.FOR_OTHER_TEAMS, false, false));
        assertTrue(PaperVanishCoverage.receivesDeath(Team.OptionStatus.FOR_OWN_TEAM, false, false));
        assertFalse(PaperVanishCoverage.receivesDeath(Team.OptionStatus.FOR_OWN_TEAM, true, false));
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
