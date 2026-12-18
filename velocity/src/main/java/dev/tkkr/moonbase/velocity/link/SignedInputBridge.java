package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import dev.tkkr.moonbase.link.SignedCommands;

import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

/** Applies proxy decisions after the backend has processed the original signed input. */
public final class SignedInputBridge {
    private final ProxyServer proxy;
    private final BiFunction<ServerConnection, SignedCommands.Decision, CompletableFuture<Boolean>> arm;

    public SignedInputBridge(ProxyServer proxy, NetworkUtilities utilities) {
        this(proxy, utilities::armSignedCommand);
    }

    SignedInputBridge(ProxyServer proxy,
                      BiFunction<ServerConnection, SignedCommands.Decision, CompletableFuture<Boolean>> arm) {
        this.proxy = proxy;
        this.arm = arm;
    }

    @Subscribe(priority = Short.MIN_VALUE)
    @SuppressWarnings("deprecation")
    public void preserveChatChain(PlayerChatEvent event) {
        if (event.getPlayer().getCurrentServer().isPresent()) {
            // The backend processes the original signature and suppresses the native rendering.
            event.setResult(PlayerChatEvent.ChatResult.allowed());
        }
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public EventTask preserveCommandChain(CommandExecuteEvent event) {
        var invocation = event.getInvocationInfo();
        if (invocation.source() != CommandExecuteEvent.Source.PLAYER
                || invocation.signedState() == CommandExecuteEvent.SignedState.UNSIGNED
                || invocation.signedState() == CommandExecuteEvent.SignedState.UNSUPPORTED
                || !(event.getCommandSource() instanceof Player player)) {
            return null;
        }

        // A switch during command resolution must never arm the next backend.
        var source = player.getCurrentServer().orElse(null);
        if (source == null) return null;

        var result = event.getResult();
        String original = event.getCommand();
        String replacement = result.getCommand().orElse(null);
        boolean cancelled = !result.isAllowed() && !result.isForwardToServer();
        if (!cancelled && (replacement == null || replacement.equals(original))) {
            return null;
        }
        if (!cancelled && !result.isForwardToServer() && proxy.getCommandManager().hasCommand(root(original))) {
            return null;
        }

        var decision = new SignedCommands.Decision(original, cancelled ? null : replacement);
        return EventTask.resumeWhenComplete(arm.apply(source, decision).handle((armed, error) -> {
            if (error == null && Boolean.TRUE.equals(armed) && player.getCurrentServer().orElse(null) == source) {
                event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
            } else {
                event.setResult(CommandExecuteEvent.CommandResult.denied());
            }
            return null;
        }));
    }

    private static String root(String command) {
        String stripped = command.stripLeading();
        int end = stripped.indexOf(' ');
        return end < 0 ? stripped : stripped.substring(0, end);
    }
}
