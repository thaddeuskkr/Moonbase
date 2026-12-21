package dev.tkkr.moonbase.velocity.discord;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import dev.tkkr.moonbase.utility.CommandRestrictions;
import dev.tkkr.moonbase.utility.MailCommands;
import dev.tkkr.moonbase.utility.PlayerActivity;
import dev.tkkr.moonbase.core.model.SenderContext;
import dev.tkkr.moonbase.velocity.service.MailService;
import dev.tkkr.moonbase.velocity.service.VelocityChatService;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Invoked on the bot's interaction worker. Never dispatch player-supplied text as a command. */
public record DiscordMessages(SenderLookup access, VelocityChatService chat, MailService mail,
                              CommandRestrictions restrictions) {
    @FunctionalInterface
    public interface SenderLookup {
        SenderContext linkedSender(UUID id, String name, String server, String command, CommandRestrictions restrictions);
    }

    private record Account(UUID id, String name, String server, Player player, ServerConnection connection) {
        boolean current(DiscordCommand.Context context) {
            Player online = context.proxy().getPlayer(id).orElse(null);
            return online == player && (online == null || online.isActive() && !context.hidden().test(online)
                    && online.getCurrentServer().orElse(null) == connection);
        }
    }

    private static Account account(DiscordCommand.Context context, Set<String> servers, UUID id, String name, boolean offline) {
        var proxy = context.proxy();
        Player online = (id == null ? proxy.getPlayer(name) : proxy.getPlayer(id)).orElse(null);
        if (online != null) {
            var connection = online.getCurrentServer().orElse(null);
            if (connection == null || context.hidden().test(online)) return null;
            String server = connection.getServerInfo().getName();
            return servers.contains(server.toLowerCase(Locale.ROOT))
                    ? new Account(online.getUniqueId(), online.getUsername(), server, online, connection) : null;
        }
        if (!offline) return null;
        var store = context.activity();
        var lookup = (id == null ? store.find(name) : store.find(id)).toCompletableFuture()
                .orTimeout(5, TimeUnit.SECONDS).join();
        PlayerActivity.View view = lookup == null ? null : lookup.view();
        if (view == null || view.hidden() || view.online() || !servers.contains(view.server().toLowerCase(Locale.ROOT))) return null;
        return new Account(view.id(), view.name(), view.server(), null, null);
    }

    boolean send(DiscordCommand.Context context, Set<String> servers, UUID id, String discord, String name,
                 String text, boolean letter) {
        if (name.isBlank() || name.length() > 64 || text.isBlank() || text.length() > 256
                || text.chars().anyMatch(Character::isISOControl)) return false;
        Account source = account(context, servers, id, null, true);
        if (source == null) return false;
        Account destination = account(context, servers, null, name, letter);
        if (destination == null || destination.id().equals(id)) return false;
        var sender = access.linkedSender(id, source.name(), source.server(), letter ? "mail" : "message", restrictions);
        if (sender == null) return false;
        var target = new MailCommands.Recipient(destination.id(), destination.name());
        BooleanSupplier current = () -> context.messaging().get() == this && discord.equals(context.state().account(id))
                && source.current(context) && destination.current(context);
        if (!current.getAsBoolean()) return false;
        return (letter ? mail.fromDiscord(sender, target, text, current)
                : chat.fromDiscord(sender, target, text, false, current)).toCompletableFuture().join();
    }
}
