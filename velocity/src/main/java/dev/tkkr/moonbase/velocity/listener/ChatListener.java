package dev.tkkr.moonbase.velocity.listener;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.proxy.Player;
import dev.tkkr.moonbase.core.model.RouteDecision;
import dev.tkkr.moonbase.core.service.GroupChannels;
import dev.tkkr.moonbase.velocity.service.VelocityChatService;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;

import java.util.concurrent.CompletableFuture;

public final class ChatListener {
    private final VelocityChatService chat;
    private final PlayerStateService states;
    private final ResponseService responses;

    public ChatListener(
            VelocityChatService chat,
            PlayerStateService states,
            ResponseService responses
    ) {
        this.chat = chat;
        this.states = states;
        this.responses = responses;
    }

    @Subscribe(priority = Short.MIN_VALUE / 2)
    public EventTask onChat(PlayerChatEvent event) {
        if (!event.getResult().isAllowed()) {
            return null;
        }
        Player player = event.getPlayer();
        String message = event.getResult().getMessage().orElse(event.getMessage());
        String activeChannel = states.activeChannel(player.getUniqueId());
        var groupId = GroupChannels.groupId(activeChannel);
        var decisionStage = groupId.isPresent()
                ? chat.interceptGroup(player, groupId.get(), message)
                : chat.interceptChannel(player, activeChannel, message);
        CompletableFuture<Void> completion = decisionStage.handle((decision, error) -> {
                    if (error != null) {
                        player.sendMessage(responses.message(
                                ResponseKey.FEEDBACK_MODERATION_FAILED));
                    } else if (decision instanceof RouteDecision.Denied denied) {
                        player.sendMessage(responses.denial(denied.reason()));
                    }
                    return (Void) null;
                })
                .toCompletableFuture();
        return EventTask.resumeWhenComplete(completion);
    }
}
