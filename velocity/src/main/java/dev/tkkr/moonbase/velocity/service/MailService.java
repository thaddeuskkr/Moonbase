package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.core.model.SenderContext;
import dev.tkkr.moonbase.utility.ClickArguments;
import dev.tkkr.moonbase.utility.MailCommands;
import dev.tkkr.moonbase.utility.MailStore;
import dev.tkkr.moonbase.utility.UtilitySettings;
import dev.tkkr.moonbase.velocity.delivery.VelocityDeliveryService.PrivateNotice;
import dev.tkkr.moonbase.velocity.storage.ActivityStore;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.slf4j.Logger;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * Offline mail for the network: {@code /mail} and the unread notice when a player joins. Recipients are players
 * the activity records know, so mail reaches players who are offline or connected to another proxy. Sending follows
 * the private-message rules, so mutes, ignores, and {@code /dmtoggle} apply.
 */
public final class MailService implements AutoCloseable {
    private final ProxyServer proxy;
    private final MailStore store;
    private final ActivityStore activity;
    private final VelocityChatService chat;
    private final ResponseService responses;
    private final MailCommands commands;
    private volatile UtilitySettings utilities;

    public MailService(ProxyServer proxy, MailStore store, ActivityStore activity, VelocityChatService chat,
                       ResponseService responses, Logger logger, UtilitySettings utilities) {
        this.proxy = proxy;
        this.store = store;
        this.activity = activity;
        this.chat = chat;
        this.responses = responses;
        this.utilities = utilities;
        commands = new MailCommands(store, Clock.systemUTC(), () -> this.utilities.mail(),
                () -> this.utilities.timezone(), logger::warn);
    }

    private volatile PrivateNotice notice = (id, sender, text) -> {};

    public void onDelivery(PrivateNotice listener) {
        notice = listener;
    }

    public CompletionStage<Boolean> fromDiscord(SenderContext sender,
                                                MailCommands.Recipient target, String text,
                                                BooleanSupplier current) {
        var sent = new AtomicBoolean();
        return commands.send(new MailCommands.Sender() {
            public UUID id() { return sender.playerId(); }
            public String name() { return sender.playerName(); }
            public void send(String key, String fallback, Map<String, String> values) {}
            public boolean allowed(String permission) { return false; }
            public CompletionStage<MailCommands.Recipient> find(String name) {
                return CompletableFuture.completedFuture(target);
            }
            public CompletionStage<Boolean> authorize(MailCommands.Recipient recipient, String body) {
                return chat.fromDiscord(sender, recipient, body, true, current);
            }
            public void delivered(MailCommands.Recipient recipient) {
                sent.set(true);
                received(recipient, id(), name());
            }
        }, target, text).thenApply(ignored -> sent.get());
    }

    private void received(MailCommands.Recipient recipient, UUID sender, String name) {
        proxy.getPlayer(recipient.id()).ifPresent(online -> online.sendMessage(responses.backend("mail-received",
                "<yellow>You have new mail from <player>. Use "
                + ClickArguments.run("/mail read", "green") + " to read it.</yellow>",
                ResponseService.text("player", name))));
        notice.send(recipient.id(), sender, "New Minecraft mail from " + name + ". Use /mail read in game.");
    }

    public void reconfigure(UtilitySettings utilities) {
        this.utilities = utilities;
    }

    /** The {@code /mail} command. Its permission is checked where it is registered. */
    public SimpleCommand command() {
        return new SimpleCommand() {
            @Override
            public void execute(Invocation invocation) {
                if (invocation.source() instanceof Player player) {
                    commands.execute(sender(player), invocation.arguments());
                } else {
                    invocation.source().sendMessage(responses.backend("mail-player-only",
                            "<red>Only players can use mail.</red>"));
                }
            }

            @Override
            public List<String> suggest(Invocation invocation) {
                return invocation.source() instanceof Player player
                        ? suggestions(player, invocation.arguments()) : List.of();
            }
        };
    }

    private List<String> suggestions(Player player, String[] args) {
        String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        Stream<String> values;
        if (args.length <= 1) {
            values = Stream.of("read", "send", "clear");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("send")) {
            values = proxy.getAllPlayers().stream().filter(other -> other != player && chat.canSee(player, other))
                    .map(Player::getUsername).sorted(String.CASE_INSENSITIVE_ORDER);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("clear")) {
            values = Stream.of("all", "read");
        } else {
            values = Stream.empty();
        }
        return values.filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }

    public CompletionStage<Void> send(Player player, MailCommands.Recipient recipient, String text) {
        return commands.send(sender(player), recipient, text);
    }

    public CompletionStage<Integer> unread(java.util.UUID player) {
        return commands.unread(player);
    }

    /** Tells a player who joined the network how much unread mail is waiting. */
    @Subscribe
    public void joined(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        if (event.getPreviousServer() == null && player.hasPermission("moonbase.command.mail")) {
            commands.joined(player.getUniqueId(), sender(player));
        }
    }

    private MailCommands.Sender sender(Player player) {
        return new MailCommands.Sender() {
            @Override
            public UUID id() {
                return player.getUniqueId();
            }

            @Override
            public String name() {
                return player.getUsername();
            }

            @Override
            public void send(String key, String fallback, Map<String, String> values) {
                player.sendMessage(responses.backend(key, fallback, tags(values)));
            }

            @Override
            public boolean allowed(String permission) {
                return player.hasPermission(permission);
            }

            @Override
            public CompletionStage<MailCommands.Recipient> find(String name) {
                Player online = proxy.getPlayer(name).filter(target -> chat.canSee(player, target)).orElse(null);
                if (online != null) {
                    return CompletableFuture.completedFuture(
                            new MailCommands.Recipient(online.getUniqueId(), online.getUsername()));
                }
                return activity.find(name).thenApply(lookup -> lookup == null ? null
                        : new MailCommands.Recipient(lookup.view().id(), lookup.view().name()));
            }

            @Override
            public CompletionStage<Boolean> authorize(MailCommands.Recipient recipient, String text) {
                return chat.authorizeDirect(player, recipient.id(), recipient.name(), text);
            }

            @Override
            public void delivered(MailCommands.Recipient recipient) {
                received(recipient, player.getUniqueId(), player.getUsername());
            }
        };
    }

    private static TagResolver[] tags(Map<String, String> values) {
        return values.entrySet().stream().map(entry -> ResponseService.text(entry.getKey(), entry.getValue()))
                .toArray(TagResolver[]::new);
    }

    @Override
    public void close() {
        store.close();
    }
}
