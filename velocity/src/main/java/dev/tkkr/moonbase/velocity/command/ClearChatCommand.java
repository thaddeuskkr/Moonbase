package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.service.NetworkMessageService;
import dev.tkkr.moonbase.velocity.service.ResponseService;

import java.util.List;
import java.util.Locale;

public final class ClearChatCommand implements SimpleCommand {
    private final NetworkMessageService messages;
    private final ChannelRegistry channels;
    private final VelocityAccessController access;
    private final ResponseService responses;

    public ClearChatCommand(
            NetworkMessageService messages,
            ChannelRegistry channels,
            VelocityAccessController access,
            ResponseService responses
    ) {
        this.messages = messages;
        this.channels = channels;
        this.access = access;
        this.responses = responses;
    }

    @Override
    public void execute(Invocation invocation) {
        if (invocation.arguments().length != 1) {
            invocation.source().sendMessage(responses.message(ResponseKey.CLEAR_USAGE));
            return;
        }

        ChannelDefinition channel = channels.find(invocation.arguments()[0]).orElse(null);
        if (channel == null) {
            invocation.source().sendMessage(responses.message(ResponseKey.CLEAR_UNKNOWN));
            return;
        }
        if (channel.scope() == ChannelScope.SERVER
                && (!(invocation.source() instanceof Player player)
                || player.getCurrentServer().isEmpty())) {
            invocation.source().sendMessage(responses.message(ResponseKey.CLEAR_PLAYER_REQUIRED));
            return;
        }

        VelocityAccessController.Meta meta = invocation.source() instanceof Player player
                ? access.meta(player) : VelocityAccessController.Meta.NONE;
        messages.clearChat(invocation.source(), channel, meta.prefix(), meta.suffix()).exceptionally(error -> {
            invocation.source().sendMessage(responses.message(ResponseKey.CLEAR_FAILED));
            return null;
        });
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        if (invocation.arguments().length > 1) {
            return List.of();
        }
        String prefix = invocation.arguments().length == 0
                ? ""
                : invocation.arguments()[0].toLowerCase(Locale.ROOT);
        return channels.all().stream()
                .map(ChannelDefinition::id)
                .filter(id -> id.startsWith(prefix))
                .sorted()
                .toList();
    }
}
