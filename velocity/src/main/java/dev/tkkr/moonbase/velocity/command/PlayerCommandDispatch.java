package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;

import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** Runs a command as a player the way Velocity runs one the player typed. */
public final class PlayerCommandDispatch {
    private PlayerCommandDispatch() {
    }

    /**
     * Runs {@code command}, without its slash, as {@code player}. Moonbase's command listeners may deny, rewrite, or
     * forward it first, so {@code command-restrictions} and the vanilla forwarding of {@code tp} and {@code list} still
     * apply. Velocity runs the command when it has one for this player, and otherwise hands it to {@code backend}.
     * Completes with whether Velocity or the backend ran it.
     */
    public static CompletableFuture<Boolean> run(ProxyServer proxy, Player player, String command,
                                                 Function<String, CompletableFuture<Boolean>> backend) {
        return proxy.getEventManager().fire(new CommandExecuteEvent(player, command)).thenCompose(event -> {
            CommandExecuteEvent.CommandResult result = event.getResult();
            String effective = result.getCommand().orElse(command);
            if (result.isForwardToServer()) {
                return backend.apply(effective);
            }
            if (!result.isAllowed()) {
                return CompletableFuture.completedFuture(false);
            }
            return proxy.getCommandManager().executeImmediatelyAsync(player, effective)
                    .thenCompose(ran -> ran ? CompletableFuture.completedFuture(true) : backend.apply(effective));
        });
    }
}
