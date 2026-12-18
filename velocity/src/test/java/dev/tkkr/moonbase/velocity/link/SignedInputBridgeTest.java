package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SignedInputBridgeTest {
    @Test
    void aServerSwitchCannotRetargetACancellationOrForwardTheOriginal() {
        ServerConnection first = connection();
        ServerConnection second = connection();
        var current = new AtomicReference<>(first);
        Player player = (Player) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Player.class},
                (self, method, args) -> switch (method.getName()) {
                    case "getCurrentServer" -> Optional.of(current.getAndSet(second));
                    default -> null;
                });
        var event = new CommandExecuteEvent(player, "say cancelled", new CommandExecuteEvent.InvocationInfo(
                CommandExecuteEvent.SignedState.SIGNED_WITH_ARGS, CommandExecuteEvent.Source.PLAYER));
        event.setResult(CommandExecuteEvent.CommandResult.denied());
        var sent = new AtomicReference<ServerConnection>();
        var bridge = new SignedInputBridge(null, (connection, decision) -> {
            sent.set(connection);
            assertNull(decision.replacement());
            return CompletableFuture.completedFuture(true);
        });

        bridge.preserveCommandChain(event);
        assertSame(first, sent.get());
        assertFalse(event.getResult().isForwardToServer());
        assertFalse(event.getResult().isAllowed());
    }

    private ServerConnection connection() {
        return (ServerConnection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{ServerConnection.class}, (self, method, args) -> null);
    }
}
