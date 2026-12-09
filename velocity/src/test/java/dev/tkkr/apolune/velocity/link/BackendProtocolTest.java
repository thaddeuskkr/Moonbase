package dev.tkkr.apolune.velocity.link;

import dev.tkkr.apolune.link.BackendActions;
import dev.tkkr.apolune.link.BackendActions.Action;
import dev.tkkr.apolune.link.BackendActions.Type;
import dev.tkkr.apolune.link.LinkAuthentication;
import dev.tkkr.apolune.link.SignedCommands;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BackendProtocolTest {
    private final byte[] secret = LinkAuthentication.secret("test-key-for-protocol-verification-only");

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
}
