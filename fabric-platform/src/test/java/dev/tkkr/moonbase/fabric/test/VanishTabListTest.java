package dev.tkkr.moonbase.fabric.test;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VanishTabListTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void initialTabListFiltersVanishedPlayersAndKeepsTheViewer() {
        var viewer = mock(ServerPlayer.class);
        var hidden = mock(ServerPlayer.class);
        when(viewer.getUUID()).thenReturn(UUID.randomUUID());
        when(hidden.getUUID()).thenReturn(UUID.randomUUID());

        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        var playerList = mock(PlayerList.class);
        when(hidden.level()).thenReturn(level);
        when(level.getServer()).thenReturn(server);
        when(server.getPlayerList()).thenReturn(playerList);
        when(playerList.getPlayers()).thenReturn(List.of(hidden));

        var roster = List.of(viewer, hidden);
        try {
            MinecraftVanish.setVanished(hidden, true);
            assertEquals(List.of(viewer), MinecraftVanish.visiblePlayers(viewer, roster));
            assertEquals(roster, MinecraftVanish.visiblePlayers(hidden, roster));
        } finally {
            MinecraftVanish.disconnected(hidden);
        }
        assertEquals(roster, MinecraftVanish.visiblePlayers(viewer, roster));
    }

    @Test
    void vanillaJoinAndLeaveMessagesForVanishedPlayersAreSuppressed() {
        UUID id = UUID.randomUUID();
        var hidden = mock(ServerPlayer.class);
        when(hidden.getUUID()).thenReturn(id);
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        var playerList = mock(PlayerList.class);
        when(hidden.level()).thenReturn(level);
        when(level.getServer()).thenReturn(server);
        when(server.getPlayerList()).thenReturn(playerList);
        when(playerList.getPlayers()).thenReturn(List.of(hidden));
        Component name = playerName("Hidden", id);
        Component other = playerName("Visible", UUID.randomUUID());

        assertFalse(MinecraftVanish.suppressed(Component.translatable("multiplayer.player.joined", name)));
        try {
            MinecraftVanish.setVanished(hidden, true);
            assertTrue(MinecraftVanish.suppressed(Component.translatable("multiplayer.player.joined", name)));
            assertTrue(MinecraftVanish.suppressed(Component.translatable("multiplayer.player.joined.renamed", name, "Old")));
            assertFalse(MinecraftVanish.suppressed(Component.translatable("multiplayer.player.joined", other)));
            assertFalse(MinecraftVanish.suppressed(Component.translatable("death.attack.generic", name)));
        } finally {
            MinecraftVanish.disconnected(hidden);
        }
        // Vanilla may announce the leave after the loader reports the disconnect; that one notice is still hidden.
        assertTrue(MinecraftVanish.suppressed(Component.translatable("multiplayer.player.left", name)));
        assertFalse(MinecraftVanish.suppressed(Component.translatable("multiplayer.player.left", name)));
    }

    @Test
    void advancementAnnouncementsForVanishedPlayersReachOnlyThoseWhoCanSeeThem() {
        UUID id = UUID.randomUUID();
        var hidden = mock(ServerPlayer.class);
        when(hidden.getUUID()).thenReturn(id);
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        var playerList = mock(PlayerList.class);
        when(hidden.level()).thenReturn(level);
        when(level.getServer()).thenReturn(server);
        when(server.getPlayerList()).thenReturn(playerList);
        when(playerList.getPlayers()).thenReturn(List.of(hidden));
        when(playerList.getPlayer(id)).thenReturn(hidden);
        Component name = playerName("Hidden", id);
        Component advancement = Component.translatable("chat.type.advancement.task", name, "Stone Age");

        assertFalse(MinecraftVanish.hideAnnouncement(server, advancement));
        try {
            MinecraftVanish.setVanished(hidden, true);
            verify(server, never()).sendSystemMessage(advancement);
            assertTrue(MinecraftVanish.hideAnnouncement(server, advancement));
            assertTrue(MinecraftVanish.hideAnnouncement(server,
                    Component.translatable("chat.type.advancement.challenge", name, "Monsters Hunted")));
            // The console and the vanished player still see their own advancement.
            verify(server).sendSystemMessage(advancement);
            verify(hidden).sendSystemMessage(advancement);
        } finally {
            MinecraftVanish.disconnected(hidden);
        }
        assertFalse(MinecraftVanish.hideAnnouncement(server, advancement));
    }

    @Test
    void hiddenVictimIsSilentAndHiddenAttackerLeavesOnlyTheCause() {
        UUID id = UUID.randomUUID();
        var hidden = mock(ServerPlayer.class);
        var viewer = mock(ServerPlayer.class);
        when(hidden.getUUID()).thenReturn(id);
        when(viewer.getUUID()).thenReturn(UUID.randomUUID());
        viewer.connection = mock(net.minecraft.server.network.ServerGamePacketListenerImpl.class);
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        var playerList = mock(PlayerList.class);
        when(hidden.level()).thenReturn(level);
        when(level.getServer()).thenReturn(server);
        when(server.getPlayerList()).thenReturn(playerList);
        when(playerList.getPlayers()).thenReturn(List.of(hidden, viewer));
        when(playerList.getPlayer(id)).thenReturn(hidden);
        Component name = playerName("Hidden", id);
        Component victim = playerName("Victim", viewer.getUUID());
        when(viewer.getDisplayName()).thenReturn(victim);
        Component died = Component.translatable("death.attack.generic", name);
        // A vanished killer is named in the second argument of someone else's death message.
        Component killed = Component.translatable("death.attack.player", victim, name);
        Component unrelated = Component.translatable("death.attack.generic", victim);

        assertFalse(MinecraftVanish.hideAnnouncement(server, died));
        try {
            MinecraftVanish.setVanished(hidden, true);
            assertTrue(MinecraftVanish.hideAnnouncement(server, died));
            assertTrue(MinecraftVanish.hideAnnouncement(server, killed));
            assertFalse(MinecraftVanish.hideAnnouncement(server, unrelated));
            assertEquals(Component.empty(), MinecraftVanish.deathMessage(hidden, died));
            assertEquals(unrelated, MinecraftVanish.deathMessage(viewer, killed));
            assertEquals(Component.translatable("death.attack.lava", victim), MinecraftVanish.deathMessage(viewer,
                    Component.translatable("death.attack.lava.player", victim, name)));
            assertEquals(Component.translatable("death.fell.accident.generic", victim), MinecraftVanish.deathMessage(viewer,
                    Component.translatable("death.fell.assist.item", victim, name, Component.literal("Sword"))));
            verify(hidden, never()).sendSystemMessage(died);
            verify(hidden, never()).sendSystemMessage(killed);
            verify(viewer, never()).sendSystemMessage(died);
            verify(viewer, never()).sendSystemMessage(killed);
        } finally {
            MinecraftVanish.disconnected(hidden);
        }
    }

    @Test
    void mobsAndCountsIgnoreVanishedPlayers() {
        var hidden = mock(ServerPlayer.class);
        var awake = mock(ServerPlayer.class);
        var receiver = mock(ServerPlayer.class);
        when(hidden.getUUID()).thenReturn(UUID.randomUUID());
        when(awake.getUUID()).thenReturn(UUID.randomUUID());
        when(receiver.getUUID()).thenReturn(UUID.randomUUID());
        hidden.connection = mock(net.minecraft.server.network.ServerGamePacketListenerImpl.class);
        awake.connection = mock(net.minecraft.server.network.ServerGamePacketListenerImpl.class);
        when(hidden.isAlive()).thenReturn(true);
        when(hidden.isSleeping()).thenReturn(true);
        when(hidden.canBeSeenByAnyone()).thenCallRealMethod();
        when(hidden.makeWaypointConnectionWith(receiver)).thenCallRealMethod();
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        var playerList = mock(PlayerList.class);
        when(hidden.level()).thenReturn(level);
        when(level.getServer()).thenReturn(server);
        when(server.getPlayerList()).thenReturn(playerList);
        when(playerList.getPlayers()).thenReturn(List.of(hidden, awake));
        var sleep = new net.minecraft.server.players.SleepStatus();

        doAnswer(call -> {
            sleep.update(List.of(hidden, awake));
            return null;
        }).when(level).updateSleepingPlayerList();
        assertTrue(hidden.canBeSeenByAnyone());
        sleep.update(List.of(hidden, awake));
        assertEquals(1, sleep.amountSleeping());
        try {
            MinecraftVanish.setVanished(hidden, true);
            assertFalse(hidden.canBeSeenByAnyone());
            assertTrue(hidden.makeWaypointConnectionWith(receiver).isEmpty());
            assertEquals(List.of(awake), MinecraftVanish.unvanished(List.of(hidden, awake)));
            assertEquals(0, sleep.amountSleeping());
            assertEquals(1, sleep.sleepersNeeded(100));
            MinecraftVanish.setVanished(hidden, false);
            assertEquals(2, sleep.sleepersNeeded(100));
            MinecraftVanish.setVanished(hidden, true);
            sleep.update(List.of(hidden));
            assertEquals(1, sleep.amountSleeping());
        } finally {
            MinecraftVanish.disconnected(hidden);
        }
        assertTrue(hidden.canBeSeenByAnyone());
    }

    @Test
    void afkPlayersNeitherRaiseTheThresholdNorSupplySleepers() {
        var level = mock(ServerLevel.class);
        var players = java.util.stream.Stream.generate(() -> mock(ServerPlayer.class)).limit(4).toList();
        for (var player : players) {
            when(player.getUUID()).thenReturn(UUID.randomUUID());
            when(player.level()).thenReturn(level);
        }
        var away = players.getFirst();
        when(away.isSleeping()).thenReturn(true);
        when(away.isSleepingLongEnough()).thenReturn(true);
        when(players.get(1).isSleeping()).thenReturn(true);
        when(players.get(1).isSleepingLongEnough()).thenReturn(true);
        var sleep = new net.minecraft.server.players.SleepStatus();
        doAnswer(call -> {
            sleep.update(players);
            return null;
        }).when(level).updateSleepingPlayerList();
        try {
            MinecraftVanish.afkChanged(away, true);
            assertEquals(3, sleep.sleepersNeeded(100));
            assertEquals(2, sleep.sleepersNeeded(50));
            assertEquals(1, sleep.amountSleeping());
            assertFalse(sleep.areEnoughDeepSleeping(50, players));
            assertEquals(List.of(), MinecraftVanish.sleepers(List.of(away)));
            MinecraftVanish.afkChanged(players.getLast(), true);
            assertTrue(sleep.areEnoughDeepSleeping(50, players));
        } finally {
            MinecraftVanish.afkChanged(away, false);
            MinecraftVanish.afkChanged(players.getLast(), false);
        }
        assertEquals(4, sleep.sleepersNeeded(100));
        assertEquals(2, sleep.amountSleeping());
    }

    @Test
    void arrivingPlayerStaysHiddenUntilTheProxyAnswers() {
        var viewer = mock(ServerPlayer.class);
        var arriving = mock(ServerPlayer.class);
        when(viewer.getUUID()).thenReturn(UUID.randomUUID());
        when(arriving.getUUID()).thenReturn(UUID.randomUUID());
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        var playerList = mock(PlayerList.class);
        when(arriving.level()).thenReturn(level);
        when(level.getServer()).thenReturn(server);
        when(server.getPlayerList()).thenReturn(playerList);
        arriving.connection = mock(net.minecraft.server.network.ServerGamePacketListenerImpl.class);
        var roster = List.of(viewer, arriving);
        viewer.connection = mock(net.minecraft.server.network.ServerGamePacketListenerImpl.class);
        when(playerList.getPlayers()).thenReturn(roster);
        when(playerList.getPlayer(arriving.getUUID())).thenReturn(arriving);
        Component name = playerName("Arriving", arriving.getUUID());
        Component advancement = Component.translatable("chat.type.advancement.task", name, "Stone Age");
        Component death = Component.translatable("death.attack.fall", name);

        try {
            MinecraftVanish.hold(arriving);
            assertEquals(List.of(viewer), MinecraftVanish.visiblePlayers(viewer, roster));
            assertTrue(MinecraftVanish.canSee(arriving, arriving));
            assertFalse(MinecraftVanish.hidden(arriving));
            assertEquals(List.of(viewer), MinecraftVanish.unvanished(roster));
            assertTrue(MinecraftVanish.hideAnnouncement(server, advancement));
            assertTrue(MinecraftVanish.hideAnnouncement(server, death));
            verify(viewer, never()).sendSystemMessage(advancement);
            verify(viewer, never()).sendSystemMessage(death);

            MinecraftVanish.setVanished(arriving, false);
            assertEquals(roster, MinecraftVanish.unvanished(roster));
            assertFalse(MinecraftVanish.hideAnnouncement(server, death));
            assertEquals(roster, MinecraftVanish.visiblePlayers(viewer, roster));

            MinecraftVanish.hold(arriving);
            MinecraftVanish.setVanished(arriving, true);
            assertTrue(MinecraftVanish.hidden(arriving));
            assertEquals(List.of(viewer), MinecraftVanish.visiblePlayers(viewer, roster));
        } finally {
            MinecraftVanish.disconnected(arriving);
        }
        assertEquals(roster, MinecraftVanish.visiblePlayers(viewer, roster));
    }

    @Test
    void vanishedPlayersMakeNoSoundsAndOpenContainersSilently() {
        var hidden = mock(ServerPlayer.class);
        var viewer = mock(ServerPlayer.class);
        when(hidden.getUUID()).thenReturn(UUID.randomUUID());
        when(viewer.getUUID()).thenReturn(UUID.randomUUID());
        hidden.connection = mock(net.minecraft.server.network.ServerGamePacketListenerImpl.class);
        viewer.connection = mock(net.minecraft.server.network.ServerGamePacketListenerImpl.class);
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        var playerList = mock(PlayerList.class);
        when(hidden.level()).thenReturn(level);
        when(level.getServer()).thenReturn(server);
        when(server.getPlayerList()).thenReturn(playerList);
        when(playerList.getPlayers()).thenReturn(List.of(hidden, viewer));
        int[] opens = {0};
        var counter = new net.minecraft.world.level.block.entity.ContainerOpenersCounter() {
            @Override protected void onOpen(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos,
                    net.minecraft.world.level.block.state.BlockState state) { opens[0]++; }
            @Override protected void onClose(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos,
                    net.minecraft.world.level.block.state.BlockState state) { opens[0]--; }
            @Override protected void openerCountChanged(net.minecraft.world.level.Level level,
                    net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state,
                    int previous, int current) { }
            @Override public boolean isOwnContainer(net.minecraft.world.entity.player.Player player) { return true; }
        };
        var pos = net.minecraft.core.BlockPos.ZERO;
        var state = mock(net.minecraft.world.level.block.state.BlockState.class);

        assertTrue(MinecraftVanish.hearsBroadcast(viewer, hidden));
        try {
            MinecraftVanish.setVanished(hidden, true);
            assertFalse(MinecraftVanish.hearsBroadcast(viewer, hidden));
            assertTrue(MinecraftVanish.hearsBroadcast(viewer, null));
            MinecraftVanish.acting(hidden);
            assertFalse(MinecraftVanish.hearsBroadcast(viewer, null));
            assertTrue(MinecraftVanish.hearsBroadcast(viewer, viewer));
            MinecraftVanish.acting(null);
            assertTrue(MinecraftVanish.hearsBroadcast(viewer, null));

            // A double chest opens and closes both halves.
            counter.incrementOpeners(hidden, level, pos, state, 4.0);
            counter.incrementOpeners(hidden, level, pos, state, 4.0);
            assertEquals(0, counter.getOpenerCount());
            assertEquals(0, opens[0]);
            MinecraftVanish.setVanished(hidden, false);
            counter.decrementOpeners(hidden, level, pos, state);
            counter.decrementOpeners(hidden, level, pos, state);
            assertEquals(0, counter.getOpenerCount());
            assertEquals(0, opens[0]);

            // Removing one half skips its decrement. Closing the menu must clear the leftover opening.
            MinecraftVanish.setVanished(hidden, true);
            counter.incrementOpeners(hidden, level, pos, state, 4.0);
            counter.incrementOpeners(hidden, level, pos, state, 4.0);
            counter.decrementOpeners(hidden, level, pos, state);
            assertTrue(MinecraftVanish.openedSilently(hidden));
            MinecraftVanish.menuClosed(hidden);
            assertFalse(MinecraftVanish.openedSilently(hidden));
            MinecraftVanish.setVanished(hidden, false);
            counter.incrementOpeners(hidden, level, pos, state, 4.0);
            assertEquals(1, counter.getOpenerCount());
            MinecraftVanish.setVanished(hidden, true);
            counter.decrementOpeners(hidden, level, pos, state);
            assertEquals(0, counter.getOpenerCount());
        } finally {
            MinecraftVanish.acting(null);
            MinecraftVanish.disconnected(hidden);
        }
    }

    /** A display name shaped like vanilla's: the name as insertion text, and the UUID only in the hover event. */
    private static Component playerName(String name, UUID id) {
        return Component.literal(name).withStyle(style -> style.withInsertion(name).withHoverEvent(
                new net.minecraft.network.chat.HoverEvent.ShowEntity(new net.minecraft.network.chat.HoverEvent.EntityTooltipInfo(
                        mock(net.minecraft.world.entity.EntityType.class), id, Component.literal(name)))));
    }

    @Test
    void vanishMixinsApplyToVanilla() throws ClassNotFoundException {
        for (String target : List.of("net.minecraft.world.entity.LivingEntity",
                "net.minecraft.server.commands.ListPlayersCommand", "net.minecraft.server.players.SleepStatus",
                "net.minecraft.server.MinecraftServer", "net.minecraft.server.level.ServerPlayer",
                "net.minecraft.server.players.PlayerList", "net.minecraft.server.level.ServerLevel",
                "net.minecraft.server.network.ServerGamePacketListenerImpl",
                "net.minecraft.world.level.block.entity.ContainerOpenersCounter",
                "net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity")) {
            Class<?> type = Class.forName(target, false, getClass().getClassLoader());
            assertTrue(java.util.Arrays.stream(type.getDeclaredMethods()).anyMatch(method -> method.getName().contains("moonbase$")),
                    target + " has no Moonbase mixin handler");
        }
        assertTrue(dev.tkkr.moonbase.minecraft.mixin.ChunkMapAccessor.class
                .isAssignableFrom(net.minecraft.server.level.ChunkMap.class));
        assertTrue(dev.tkkr.moonbase.minecraft.VanishTracker.class
                .isAssignableFrom(Class.forName("net.minecraft.server.level.ChunkMap$TrackedEntity")));
    }
}
