package dev.tkkr.moonbase.velocity.listener;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.service.VelocityChatService;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

public final class VanillaCommandBypassListener {
    private final ProxyServer proxy;
    private final VelocityChatService chat;
    private final PlayerStateService states;
    private final ResponseService responses;

    public VanillaCommandBypassListener(
            ProxyServer proxy,
            VelocityChatService chat,
            PlayerStateService states,
            ResponseService responses
    ) {
        this.proxy = proxy;
        this.chat = chat;
        this.states = states;
        this.responses = responses;
    }

    @Subscribe
    public EventTask onCommand(CommandExecuteEvent event) {
        if (!event.getResult().isAllowed() || !(event.getCommandSource() instanceof Player sender)) {
            return null;
        }
        String[] parts = event.getCommand().trim().split("\\s+");
        if (parts.length == 0) {
            return null;
        }
        String command = parts[0].toLowerCase(Locale.ROOT);
        if (command.equals("minecraft:me")) {
            return action(event, sender, parts);
        }
        if (!command.equals("minecraft:msg")
                && !command.equals("minecraft:tell")
                && !command.equals("minecraft:w")) {
            return null;
        }
        event.setResult(CommandExecuteEvent.CommandResult.denied());
        if (!sender.hasPermission(Permissions.command("message"))) {
            sender.sendMessage(responses.message(ResponseKey.GENERAL_NO_PERMISSION));
            return null;
        }
        if (parts.length < 3) {
            sender.sendMessage(responses.message(ResponseKey.DIRECT_USAGE));
            return null;
        }
        Player recipient = proxy.getPlayer(parts[1]).orElse(null);
        if (recipient == null || recipient.equals(sender) || !chat.canSee(sender, recipient)) {
            sender.sendMessage(responses.message(ResponseKey.DIRECT_UNAVAILABLE));
            return null;
        }
        CompletableFuture<Void> future = chat.direct(sender, recipient,
                String.join(" ", Arrays.copyOfRange(parts, 2, parts.length))).toCompletableFuture();
        return EventTask.resumeWhenComplete(future);
    }

    private EventTask action(CommandExecuteEvent event, Player sender, String[] parts) {
        event.setResult(CommandExecuteEvent.CommandResult.denied());
        if (!sender.hasPermission(Permissions.command("me"))) {
            sender.sendMessage(responses.message(ResponseKey.GENERAL_NO_PERMISSION));
            return null;
        }
        CompletableFuture<Void> future = chat.action(
                sender,
                states.activeChannel(sender.getUniqueId()),
                parts.length < 2
                        ? ""
                        : String.join(" ", Arrays.copyOfRange(parts, 1, parts.length)))
                .toCompletableFuture();
        return EventTask.resumeWhenComplete(future);
    }
}
