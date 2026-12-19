package dev.tkkr.moonbase.fabric.forwarding;

import com.mojang.authlib.GameProfile;
import dev.tkkr.moonbase.minecraft.forwarding.ForwardedProfiles;
import me.drex.vanillapermissions.util.JoinCache;
import net.fabricmc.fabric.api.networking.v1.LoginPacketSender;
import net.minecraft.SharedConstants;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ForwardingQueryTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private final Connection connection = spy(new Connection(PacketFlow.SERVERBOUND));
    private final ForwardedLogin login = (ForwardedLogin) new ServerLoginPacketListenerImpl(
            mock(MinecraftServer.class), connection, false);
    private final LoginPacketSender sender = mock(LoginPacketSender.class);
    private final ArrayList<Future<?>> waits = new ArrayList<>();

    @Test
    void prefilledFloodgateProfileStillNeedsOneVerifiedReplyWithoutReplayingHello() {
        login.moonbase$setProfile(new GameProfile(new UUID(0, 1234), ".Bedrock"));
        var verified = new GameProfile(UUID.randomUUID(), "ProxyPlayer");
        var permissions = new CompletableFuture<Void>();
        try (var cache = mockStatic(JoinCache.class)) {
            cache.when(() -> JoinCache.cache(verified, connection)).thenReturn(permissions);
            startFallback();
            var query = login.moonbase$forwarding();
            assertFalse(query.resumeHello());
            assertTrue(query.startedAtQueryStart());
            cache.verifyNoInteractions();
            assertFalse(waits.getFirst().isDone());

            query.verified.complete(verified);
            cache.verify(() -> JoinCache.cache(verified, connection));
            cache.verifyNoMoreInteractions();
            assertFalse(waits.getFirst().isDone());
            permissions.complete(null);
            assertEquals(Future.State.SUCCESS, waits.getFirst().state());
        }
    }

    @Test
    void anotherLoginForTheSamePlayerCannotReleaseThisConnectionsWait() {
        var profile = new GameProfile(new UUID(0, 1234), ".Bedrock");
        var previous = (ForwardedLogin) new ServerLoginPacketListenerImpl(
                mock(MinecraftServer.class), new Connection(PacketFlow.SERVERBOUND), false);
        previous.moonbase$setProfile(profile);
        login.moonbase$setProfile(profile);
        startFallback();

        previous.moonbase$forwarding().verified.complete(profile);
        assertFalse(waits.getFirst().isDone());
        login.moonbase$forwarding().verified.complete(profile);
        assertEquals(Future.State.SUCCESS, waits.getFirst().state());
    }

    private void startFallback() {
        VelocityForwarding.startQuery(login, sender, waits::add);
        VelocityForwarding.startQuery(login, sender, waits::add);

        var packet = ArgumentCaptor.forClass(FriendlyByteBuf.class);
        verify(sender).sendPacket(eq(ForwardedProfiles.CHANNEL), packet.capture());
        try {
            assertEquals(ForwardedProfiles.CURRENT_VERSION, packet.getValue().readByte());
        } finally {
            packet.getValue().release();
        }
        assertEquals(1, waits.size());
    }

    @Test
    void earlyRequestOwnsHelloAndSuppressesTheFallback() {
        var query = login.moonbase$forwarding();
        assertTrue(query.begin(ForwardingQuery.Phase.HELLO));
        assertFalse(query.begin(ForwardingQuery.Phase.HELLO));
        VelocityForwarding.startQuery(login, sender, waits::add);
        assertTrue(query.resumeHello());
        assertFalse(query.startedAtQueryStart());
        verifyNoInteractions(sender);
    }

    @Test
    void inMemoryLoginDoesNotWaitForAProxy() {
        when(connection.isMemoryConnection()).thenReturn(true);
        VelocityForwarding.startQuery(login, sender, waits::add);
        verifyNoInteractions(sender);
        assertTrue(waits.isEmpty());
    }
}
