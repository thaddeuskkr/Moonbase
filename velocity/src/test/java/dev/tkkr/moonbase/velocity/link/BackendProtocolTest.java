package dev.tkkr.moonbase.velocity.link;

import dev.tkkr.moonbase.link.BackendActions;
import dev.tkkr.moonbase.utility.PlayerStats;
import dev.tkkr.moonbase.link.BackendActions.Action;
import dev.tkkr.moonbase.link.BackendActions.Type;
import dev.tkkr.moonbase.link.LinkAuthentication;
import dev.tkkr.moonbase.link.SignedCommands;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BackendProtocolTest {
    private final byte[] secret = LinkAuthentication.secret("test-key-for-protocol-verification-only");

    @Test
    void dialogClicksRequireTheCorrectCarrierDirectionAndUniqueId() {
        BackendActions bridge = new BackendActions(secret);
        UUID player = UUID.randomUUID();
        var action = new Action(Type.DIALOG_CLICK, "settings ui chat");
        byte[] frame = bridge.encode(player, action);
        assertNull(bridge.decode(UUID.randomUUID(), frame, true));
        assertNull(bridge.decode(player, frame, false));
        assertEquals(action, bridge.decode(player, frame, true));
        assertNull(bridge.decode(player, frame, true));
    }

    @Test
    void unsafeLandingNoticesAndConfirmationsAreBoundToTheTravelerAndDirection() {
        BackendActions bridge = new BackendActions(secret);
        UUID id = UUID.randomUUID();
        byte[] warning = bridge.encode(id, new Action(Type.UNSAFE_LANDING, "4821"));
        assertNull(bridge.decode(id, warning, false));
        assertNull(bridge.decode(UUID.randomUUID(), warning, true));
        assertEquals("4821", bridge.decode(id, warning, true).value());
        assertNull(bridge.decode(id, warning, true));
        byte[] retry = bridge.encode(id, new Action(Type.CONFIRM_LANDING, "4821"));
        assertNull(bridge.decode(id, retry, true));
        assertNull(bridge.decode(UUID.randomUUID(), retry, false));
        assertEquals(Type.CONFIRM_LANDING, bridge.decode(id, retry, false).type());
    }

    @Test
    void powerToolClicksAreAuthenticatedOneWayAndConsumedOnce() {
        BackendActions bridge = new BackendActions(secret);
        UUID id = UUID.randomUUID();
        byte[] frame = bridge.encode(id, new Action(Type.POWERTOOL_USE, "minecraft:stick"));
        assertNull(bridge.decode(id, frame, false));
        assertNull(bridge.decode(UUID.randomUUID(), frame, true));
        assertEquals("minecraft:stick", bridge.decode(id, frame, true).value());
        assertNull(bridge.decode(id, frame, true));
        byte[] command = bridge.encode(id, new Action(Type.POWERTOOL_RUN, "ping"));
        assertNull(bridge.decode(id, command, true));
        assertEquals("ping", bridge.decode(id, command, false).value());
    }

    @Test
    void presenceReportsAreBoundToOnePlayerAndAcceptedOnlyOnce() {
        var sample = new PlayerStats.Sample(0, new PlayerStats(12, 3, 4, 36_000, 64), true);
        assertFalse(PlayerStats.Sample.decode("0 12 3 4 36000 64").moved());
        assertThrows(IllegalArgumentException.class, () -> PlayerStats.Sample.decode("0 12 3 4 36000 64 extra"));
        BackendActions bridge = new BackendActions(secret);
        UUID id = UUID.randomUUID();
        byte[] frame = bridge.encode(id, new Action(Type.PRESENCE, sample.encode()));
        assertNull(bridge.decode(id, frame, false));
        assertNull(bridge.decode(UUID.randomUUID(), frame, true));
        assertEquals(sample, PlayerStats.Sample.decode(bridge.decode(id, frame, true).value()));
        assertNull(bridge.decode(id, frame, true));
        assertThrows(IllegalArgumentException.class, () -> PlayerStats.Sample.decode("-1 1 2 3 4 5"));
        assertThrows(IllegalArgumentException.class, () -> PlayerStats.Sample.decode("broken"));
    }

    @Test
    void advancementsAreBoundToTheCarrierAndConsumedOnce() {
        BackendActions bridge = new BackendActions(secret);
        UUID player = UUID.randomUUID();
        byte[] frame = bridge.advancement(player, "Alex has made the advancement [Stone Age]");
        assertNull(bridge.decode(UUID.randomUUID(), frame, true));
        assertNull(bridge.decode(player, frame, false));
        assertEquals(Type.ADVANCEMENT, bridge.decode(player, frame, true).type());
        assertNull(bridge.decode(player, frame, true));
    }

    @Test
    void deathNoticesAreBoundToTheVictimAuthenticatedBoundedAndConsumedOnce() {
        BackendActions bridge = new BackendActions(secret);
        UUID victim = UUID.randomUUID();
        byte[] frame = bridge.death(victim, "Alex fell from a high place");
        assertNull(bridge.decode(victim, frame, false));
        assertNull(bridge.decode(UUID.randomUUID(), frame, true));
        var modified = frame.clone();
        modified[modified.length - 1] ^= 1;
        assertNull(bridge.decode(victim, modified, true));
        var notice = bridge.decode(victim, frame, true);
        assertEquals(Type.DEATH, notice.type());
        assertEquals("Alex fell from a high place", notice.value());
        assertNull(bridge.decode(victim, frame, true));
        String longText = "雪".repeat(1999);
        var truncated = bridge.death(victim, longText + "💀".repeat(2000));
        assertEquals(longText, bridge.decode(victim, truncated, true).value());
    }

    @Test
    void signedCommandBindsToConnectionAndOriginalCommandAndConsumesOnce() {
        SignedCommands bridge = new SignedCommands();
        UUID sender = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        var decision = new SignedCommands.Decision("say old", "say new");
        assertTrue(bridge.arm(sender, SignedCommands.encode(decision)));

        assertNull(bridge.take(other, "say old"));
        assertNull(bridge.take(sender, "say unrelated"));
        assertEquals(decision, bridge.take(sender, "say old"));
        assertNull(bridge.take(sender, "say old"));
    }

    @Test
    void backendActionRejectsReplayAndWrongIdentityAndAuthenticatesItsReply() {
        BackendActions bridge = new BackendActions(secret);
        UUID sender = UUID.randomUUID();
        Action request = new Action(Type.TELEPORT, UUID.randomUUID().toString());
        byte[] frame = bridge.encode(sender, request);

        assertNull(bridge.execute(UUID.randomUUID(), frame, (type, value) -> fail("Wrong carrier")));
        byte[] reply = bridge.execute(sender, frame, (type, value) -> {
            assertEquals(Type.TELEPORT, type);
            assertEquals(request.value(), value);
            return true;
        });
        assertEquals(new Action(request.request(), Type.SUCCESS, ""), bridge.decode(sender, reply, true));
        assertNull(bridge.decode(sender, reply, false));
        assertNull(bridge.execute(sender, frame, (type, value) -> fail("Replayed action")));
    }

    @Test
    void rejectedActionFramesExplainTheCauseOncePerMinute() {
        java.util.List<String> warnings = new java.util.ArrayList<>();
        BackendActions bridge = new BackendActions(secret, new dev.tkkr.moonbase.link.MoonbaseLog(message -> {}, warnings::add));
        BackendActions stranger = new BackendActions(
                "a-different-link-secret-of-at-least-32-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        UUID sender = UUID.randomUUID();
        byte[] forged = stranger.encode(sender, new Action(Type.TELEPORT, "x"));

        assertNull(bridge.execute(sender, forged, (type, value) -> fail("Forged action")));
        assertNull(bridge.execute(sender, stranger.encode(sender, new Action(Type.TELEPORT, "y")),
                (type, value) -> fail("Forged action")));
        byte[] frame = bridge.encode(sender, new Action(Type.VANISH, "true"));
        bridge.execute(sender, frame, (type, value) -> true);
        bridge.execute(sender, frame, (type, value) -> fail("Replayed action"));

        assertEquals(2, warnings.size(), warnings.toString());
        org.junit.jupiter.api.Assertions.assertTrue(warnings.get(0).contains("invalid signature")
                && warnings.get(0).contains("MOONBASE_LINK_SECRET"));
        org.junit.jupiter.api.Assertions.assertTrue(warnings.get(1).contains("repeated VANISH"));
    }
}
