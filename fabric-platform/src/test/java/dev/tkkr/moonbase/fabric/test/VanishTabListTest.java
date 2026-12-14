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
        Component name = Component.literal("Hidden").withStyle(style -> style.withInsertion(id.toString()));
        Component other = Component.literal("Visible").withStyle(style -> style.withInsertion(UUID.randomUUID().toString()));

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
        Component name = Component.literal("Hidden").withStyle(style -> style.withInsertion(id.toString()));
        Component advancement = Component.translatable("chat.type.advancement.task", name, "Stone Age");

        assertFalse(MinecraftVanish.hideAdvancement(server, advancement));
        try {
            MinecraftVanish.setVanished(hidden, true);
            assertFalse(MinecraftVanish.hideAdvancement(server, Component.translatable("death.attack.generic", name)));
            verify(server, never()).sendSystemMessage(advancement);
            assertTrue(MinecraftVanish.hideAdvancement(server, advancement));
            assertTrue(MinecraftVanish.hideAdvancement(server,
                    Component.translatable("chat.type.advancement.challenge", name, "Monsters Hunted")));
            // The console and the vanished player still see their own advancement.
            verify(server).sendSystemMessage(advancement);
            verify(hidden).sendSystemMessage(advancement);
        } finally {
            MinecraftVanish.disconnected(hidden);
        }
        assertFalse(MinecraftVanish.hideAdvancement(server, advancement));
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
        when(playerList.getPlayers()).thenReturn(List.of(arriving));
        var roster = List.of(viewer, arriving);

        try {
            MinecraftVanish.hold(arriving);
            assertEquals(List.of(viewer), MinecraftVanish.visiblePlayers(viewer, roster));
            assertTrue(MinecraftVanish.canSee(arriving, arriving));
            assertFalse(MinecraftVanish.hidden(arriving));

            MinecraftVanish.setVanished(arriving, false);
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
    void vanishMixinsApplyToVanilla() throws ClassNotFoundException {
        assertTrue(dev.tkkr.moonbase.minecraft.mixin.ChunkMapAccessor.class
                .isAssignableFrom(net.minecraft.server.level.ChunkMap.class));
        assertTrue(dev.tkkr.moonbase.minecraft.VanishTracker.class
                .isAssignableFrom(Class.forName("net.minecraft.server.level.ChunkMap$TrackedEntity")));
    }
}
