package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.SimpleCommand;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.service.NetworkMessageService;
import dev.tkkr.moonbase.velocity.service.ResponseService;

public final class BroadcastCommand implements SimpleCommand {
    private final NetworkMessageService messages;
    private final int maxMessageLength;
    private final ResponseService responses;

    public BroadcastCommand(NetworkMessageService messages, AppConfig.Chat chat, ResponseService responses) {
        this.messages = messages;
        this.maxMessageLength = chat.maxMessageLength;
        this.responses = responses;
    }

    @Override
    public void execute(Invocation invocation) {
        String content = String.join(" ", invocation.arguments());
        if (content.isBlank() || content.length() > maxMessageLength) {
            invocation.source().sendMessage(responses.message(
                    ResponseKey.BROADCAST_USAGE,
                    ResponseService.text("max_length", maxMessageLength)));
            return;
        }
        messages.broadcast(invocation.source(), content).exceptionally(error -> {
            invocation.source().sendMessage(responses.deliveryFailure(error, ResponseKey.BROADCAST_FAILED));
            return null;
        });
    }
}
