package dev.tkkr.moonbase.fabric.test;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.SharedConstants;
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
import static org.mockito.Mockito.mock;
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
}
