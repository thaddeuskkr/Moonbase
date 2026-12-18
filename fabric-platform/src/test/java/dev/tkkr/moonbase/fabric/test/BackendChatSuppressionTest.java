package dev.tkkr.moonbase.fabric.test;

import dev.tkkr.moonbase.fabric.MoonbaseFabricMod;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.OutgoingChatMessage;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class BackendChatSuppressionTest {
    private MinecraftServer server;
    private PlayerList players;
    private ServerPlayer sender;
    private ServerPlayer recipient;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        new MoonbaseFabricMod().onInitializeServer();
    }

    @BeforeEach
    void setup() {
        ChatCoordination.consumed = 0;
        ChatCoordination.cancelled = false;
        server = mock(MinecraftServer.class);
        sender = mock(ServerPlayer.class);
        // PlayerList's constructor gained a notification-service parameter in 26.x.
        Object[] arguments = Arrays.stream(PlayerList.class.getConstructors()[0].getParameterTypes())
                .map(type -> type == MinecraftServer.class ? server : type == int.class ? 20 : null)
                .toArray();
        players = mock(PlayerList.class, withSettings().useConstructor(arguments)
                .defaultAnswer(CALLS_REAL_METHODS));
        recipient = mock(ServerPlayer.class);
        players.getPlayers().add(recipient);
        when(server.getPlayerList()).thenReturn(players);
    }

    @Test
    void allowedOrTimedOutDecisionsNeverReachNativeDeliveryOrLogging() {
        for (int i = 0; i < 100; i++) {
            players.broadcastChatMessage(message(), sender, mock(ChatType.Bound.class));
        }

        assertEquals(100, ChatCoordination.consumed, "coordination must run before suppression");
        verify(server, never()).logChatMessage(any(), any(), nullable(String.class));
        verify(recipient, never()).sendChatMessage(any(), anyBoolean(), any());
    }

    @Test
    void alreadyCancelledDecisionsStillGetConsumed() {
        ChatCoordination.cancelled = true;
        players.broadcastChatMessage(message(), sender, mock(ChatType.Bound.class));

        assertEquals(1, ChatCoordination.consumed);
        verify(server, never()).logChatMessage(any(), any(), nullable(String.class));
        verify(recipient, never()).sendChatMessage(any(), anyBoolean(), any());
    }

    @Test
    void consoleBroadcastsStillReachNativeDelivery() {
        CommandSourceStack console = mock(CommandSourceStack.class);
        when(console.getPlayer()).thenReturn(null);
        ChatType.Bound type = mock(ChatType.Bound.class);
        PlayerChatMessage message = message();

        players.broadcastChatMessage(message, console, type);

        assertEquals(0, ChatCoordination.consumed);
        verify(server).logChatMessage(message.decoratedContent(), type, "Not Secure");
        verify(recipient).sendChatMessage(any(OutgoingChatMessage.class), eq(false), eq(type));
    }

    @Test
    void systemMessagesAndOverlaysStillReachPlayers() {
        Component message = Component.literal("server announcement");

        players.broadcastSystemMessage(message, false);
        players.broadcastSystemMessage(message, true);

        verify(recipient).sendSystemMessage(message, false);
        verify(recipient).sendSystemMessage(message, true);
    }

    @Test
    void nativeLifecycleNoticesStaySuppressedWhileDeathMessagesAreAllowed() {
        for (String key : new String[]{"multiplayer.player.joined",
                "multiplayer.player.joined.renamed", "multiplayer.player.left"}) {
            players.broadcastSystemMessage(Component.translatable(key, "Player"), false);
        }
        verify(recipient, never()).sendSystemMessage(any(), anyBoolean());

        Component death = Component.translatable("death.attack.generic", "Player");
        players.broadcastSystemMessage(death, false);
        verify(recipient).sendSystemMessage(death, false);
    }

    private static PlayerChatMessage message() {
        return PlayerChatMessage.unsigned(UUID.randomUUID(), "repeated chat");
    }
}
