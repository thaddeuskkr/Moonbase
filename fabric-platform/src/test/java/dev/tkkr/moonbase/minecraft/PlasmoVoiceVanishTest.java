package dev.tkkr.moonbase.minecraft;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import su.plo.slib.api.entity.player.McPlayer;
import su.plo.slib.api.event.player.McPlayerVisibilityCheckEvent;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlasmoVoiceVanishTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @AfterEach
    void unregister() {
        PlasmoVoiceVanish.stop();
    }

    @Test
    void plasmoVoiceHidesVanishedPlayersFromOthersOnly() {
        ServerPlayer viewer = player();
        ServerPlayer hidden = player();
        McPlayer voiceViewer = voicePlayer(viewer);
        McPlayer voiceHidden = voicePlayer(hidden);
        var check = McPlayerVisibilityCheckEvent.INSTANCE.getInvoker();

        PlasmoVoiceVanish.start(LoggerFactory.getLogger(PlasmoVoiceVanishTest.class));
        assertFalse(check.shouldHide(voiceViewer, voiceHidden));
        try {
            // mc-slib's mod-loader server is absent here, so the change notice is skipped rather than thrown.
            MinecraftVanish.setVanished(hidden, true);
            assertTrue(check.shouldHide(voiceViewer, voiceHidden));
            assertFalse(check.shouldHide(voiceHidden, voiceViewer));
            assertFalse(check.shouldHide(voiceHidden, voiceHidden));

            PlasmoVoiceVanish.stop();
            assertFalse(check.shouldHide(voiceViewer, voiceHidden));
        } finally {
            MinecraftVanish.disconnected(hidden);
        }
    }

    private static ServerPlayer player() {
        var player = mock(ServerPlayer.class);
        when(player.getUUID()).thenReturn(UUID.randomUUID());
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        var playerList = mock(PlayerList.class);
        when(player.level()).thenReturn(level);
        when(level.getServer()).thenReturn(server);
        when(server.getPlayerList()).thenReturn(playerList);
        when(playerList.getPlayers()).thenReturn(List.of(player));
        return player;
    }

    private static McPlayer voicePlayer(ServerPlayer player) {
        var voicePlayer = mock(McPlayer.class);
        when(voicePlayer.<Object>getInstance()).thenReturn(player);
        return voicePlayer;
    }
}
