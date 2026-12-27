package dev.tkkr.moonbase.velocity.discord;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.link.NetworkUtilities;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.storage.ActivityStore;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.velocity.config.DiscordSettings;
import dev.tkkr.moonbase.velocity.delivery.VelocityDeliveryService;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;

public final class DiscordIntegration implements AutoCloseable {
    private final ProxyServer proxy;
    private final VelocityDeliveryService delivery;
    private final Predicate<Player> hidden;
    private final Logger logger;
    private final DiscordStatus monitor;
    private DiscordState state;
    private final Path statePath;
    private final ResponseService responses;
    private final ActivityStore activity;
    private final NetworkUtilities network;
    private volatile DiscordMessages messaging;

    public void messaging(DiscordMessages messaging) {
        this.messaging = messaging;
    }

    public void notifyPlayer(UUID id, UUID sender, String text) {
        var current = bot;
        if (closed || current == null || state == null) return;
        String account = state.notifications(id);
        if (account == null) return;
        try {
            current.notifyPlayer(id, account, text,
                    () -> sender == null || proxy.getPlayer(sender).filter(hidden).isEmpty());
        } catch (RuntimeException error) {
            logger.debug("Unable to queue private Discord notification ({})", error.getClass().getSimpleName());
        }
    }

    private ScheduledExecutorService worker;
    private volatile DiscordBot bot;
    private Map<String, DiscordWebhook> webhooks = Map.of();
    private volatile DiscordSettings settings;
    private volatile boolean closed;

    DiscordIntegration(ProxyServer proxy, VelocityDeliveryService delivery, Predicate<Player> hidden, Logger logger) {
        this(proxy, delivery, hidden, logger, null, null, null, null);
    }

    public DiscordIntegration(ProxyServer proxy, VelocityDeliveryService delivery, Predicate<Player> hidden, Logger logger,
                              Path directory, ResponseService responses, ActivityStore activity, NetworkUtilities network) {
        this.proxy = proxy;
        this.delivery = delivery;
        this.hidden = hidden;
        this.logger = logger;
        this.monitor = new DiscordStatus(proxy, hidden, logger);
        this.statePath = directory == null ? null : directory.resolve("discord.properties");
        this.responses = responses;
        this.activity = activity;
        this.network = network;
    }

    public record Health(String description, boolean healthy) {}

    public synchronized Health health() {
        if (bot == null) {
            return new Health(webhooks.isEmpty() ? "Disabled" : "Webhooks only", true);
        }
        if (state == null) {
            return new Health("Cannot load discord.properties", false);
        }
        return bot.health();
    }

    public void linkCommand(SimpleCommand.Invocation invocation) {
        if (!(invocation.source() instanceof Player player)) {
            invocation.source().sendMessage(responses.message(ResponseKey.DISCORD_PLAYER_ONLY));
            return;
        }
        String[] args = invocation.arguments();
        boolean link = args.length == 1 && args[0].equalsIgnoreCase("link");
        boolean unlink = args.length == 1 && args[0].equalsIgnoreCase("unlink");
        boolean notices = args.length == 2 && args[0].equalsIgnoreCase("notifications")
                && (args[1].equalsIgnoreCase("on") || args[1].equalsIgnoreCase("off"));
        if (args.length != 0 && !link && !unlink && !notices) {
            player.sendMessage(responses.message(ResponseKey.DISCORD_USAGE));
            return;
        }
        var current = bot;
        if (current == null || state == null || (link && current.session() == null)) {
            player.sendMessage(responses.message(ResponseKey.DISCORD_UNAVAILABLE));
            return;
        }
        Thread.ofVirtual().name("moonbase-discord-link").start(() -> {
            if (!player.isActive() || closed || current != bot) {
                return;
            }
            try {
                if (notices) {
                    boolean on = args[1].equalsIgnoreCase("on");
                    player.sendMessage(state.notifications(player.getUniqueId(), on)
                            ? responses.message(ResponseKey.DISCORD_NOTIFICATIONS, ResponseService.text("state", on ? "ON" : "OFF"))
                            : responses.message(ResponseKey.DISCORD_NOT_LINKED));
                    return;
                }
                if (unlink) {
                    state.unlink(player.getUniqueId());
                    player.sendMessage(responses.message(ResponseKey.DISCORD_UNLINKED));
                    return;
                }
                if (link) {
                    String code = state.issue(player);
                    if (code != null) {
                        player.sendMessage(responses.message(ResponseKey.DISCORD_CODE, ResponseService.text("code", code)));
                        return;
                    }
                }
                String account = state.account(player.getUniqueId());
                if (account == null) {
                    player.sendMessage(responses.message(ResponseKey.DISCORD_NOT_LINKED));
                } else {
                    linked(player, account);
                }
            } catch (IOException error) {
                logger.warn("Could not save Discord links");
                player.sendMessage(responses.message(ResponseKey.DISCORD_UNAVAILABLE));
            }
        });
    }

    private void linked(Player player, String account) {
        player.sendMessage(responses.message(ResponseKey.DISCORD_LINKED, ResponseService.text("account", account)));
    }

    public void configure(DiscordSettings next) {
        configure(next, (name, endpoint) -> endpoint);
    }

    synchronized void configure(DiscordSettings next, BiFunction<String, URI, URI> endpoint) {
        if (closed) {
            return;
        }
        webhooks.values().forEach(DiscordWebhook::close);
        settings = next;
        var workers = new LinkedHashMap<String, DiscordWebhook>();
        next.webhooks().forEach((name, route) -> workers.put(name,
                new DiscordWebhook(name, endpoint.apply(name, route.endpoint()), logger)));
        webhooks = Map.copyOf(workers);
        if (bot != null && !bot.reconfigure(next)) {
            bot.close();
            bot = null;
        }
        if (next.botEnabled && bot == null) {
            if (state == null) {
                try {
                    state = new DiscordState(statePath, Clock.systemUTC());
                } catch (IOException | IllegalArgumentException error) {
                    logger.warn("Cannot read discord.properties. Linking and status messages are unavailable.");
                }
            }
            var context = new DiscordCommand.Context(proxy, hidden, network, activity, state, monitor, this::linked, () -> closed ? null : messaging);
            bot = new DiscordBot(delivery, logger, next, context);
        }
        if (worker == null && (next.botEnabled || next.webhooks().values().stream().anyMatch(DiscordSettings.Outbound::lifecycle))) {
            worker = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("moonbase-discord-status").factory());
            // Let JDA populate its guild/channel cache before publishing the first board.
            worker.scheduleWithFixedDelay(this::poll, 5, 30, TimeUnit.SECONDS);
        }
    }

    private void poll() {
        var config = settings;
        try {
            monitor.sample(config, (server, online) -> lifecycle(config, server, online));
            var current = bot;
            if (current == null || state == null) {
                return;
            }
            state.expire();
            var client = current.session();
            if (client == null) {
                return;
            }
            for (var entry : config.statusChannels().entrySet()) {
                if (closed || current != bot || config != settings) {
                    return;
                }
                try {
                    monitor.publish(client, state, entry.getKey(), entry.getValue());
                } catch (RuntimeException error) {
                    logger.warn("Could not update Discord status channel {} ({})", entry.getKey(), error.getClass().getSimpleName());
                }
            }
        } catch (RuntimeException error) {
            logger.warn("Discord status check failed ({})", error.getClass().getSimpleName());
        }
    }

    private synchronized void lifecycle(DiscordSettings config, String server, boolean online) {
        if (!closed && config == settings) {
            config.webhooks().forEach((name, route) -> {
                if (route.lifecycle() && route.servers().contains(server)) {
                    webhooks.get(name).notice("", server, "",
                            online ? config.onlineMessageFormat : config.offlineMessageFormat, config);
                }
            });
        }
    }

    public synchronized void advancement(ServerConnection connection, String message) {
        Player player = connection.getPlayer();
        if (closed || webhooks.isEmpty() || message.isBlank() || !player.isActive() || hidden.test(player)) {
            return;
        }
        String server = connection.getServerInfo().getName();
        settings.webhooks().forEach((name, route) -> {
            if (route.advancements() && route.servers().contains(server.toLowerCase(Locale.ROOT))) {
                webhooks.get(name).notice(player.getUsername(), server, message, settings.advancementMessageFormat, settings);
            }
        });
    }

    public synchronized void death(ServerConnection connection, String message) {
        Player victim = connection.getPlayer();
        if (closed || webhooks.isEmpty() || message.isBlank() || !victim.isActive() || hidden.test(victim)) {
            return;
        }
        String server = connection.getServerInfo().getName();
        settings.webhooks().forEach((name, route) -> {
            if (route.deaths() && route.servers().contains(server.toLowerCase(Locale.ROOT))) {
                webhooks.get(name).death(victim.getUsername(), server, message, settings);
            }
        });
    }

    /** PlayerLifecycleListener already filters hidden sessions and creates the public vanish transitions. */
    public synchronized void presence(ApprovedMessage leave, ApprovedMessage join) {
        if (closed || webhooks.isEmpty()) {
            return;
        }
        String from = leave == null ? null : leave.senderServerId().toLowerCase(Locale.ROOT);
        String to = join == null ? null : join.senderServerId().toLowerCase(Locale.ROOT);
        settings.webhooks().forEach((name, route) -> {
            boolean wasHere = from != null && route.servers().contains(from);
            boolean isHere = to != null && route.servers().contains(to);
            if (wasHere == isHere) {
                return;
            }
            try {
                if (isHere && route.joins()) {
                    webhooks.get(name).presence(join, settings.presenceUsernameFormat, settings.joinMessageFormat);
                } else if (wasHere && route.leaves()) {
                    webhooks.get(name).presence(leave, settings.presenceUsernameFormat, settings.leaveMessageFormat);
                }
            } catch (RuntimeException error) {
                logger.warn("Could not queue Discord presence notice for route {}", name);
            }
        });
    }

    /** Capture visibility before asynchronous authorization. Unvanishing must not release queued hidden chat. */
    public synchronized Consumer<ApprovedMessage> observer(CommandSource source) {
        Player sender = source instanceof Player player ? player : null;
        var targets = webhooks;
        DiscordSettings config = settings;
        if (closed || targets.isEmpty() || (sender != null && hidden.test(sender))) {
            return ignored -> {};
        }
        return message -> {
            if (sender != null && (!sender.isActive() || hidden.test(sender))) {
                return;
            }
            var servers = message.targetServers();
            boolean alert = message.routeKind() == RouteKind.ALERT;
            config.webhooks().forEach((name, route) -> {
                var webhook = targets.get(name);
                if (message.routeKind() == RouteKind.CHANNEL && sender != null
                        && route.forwards(message.senderServerId(), message.channelId())) {
                    webhook.offer(message, sender.isOnlineMode(), config);
                } else if (route.broadcasts() && (alert && message.channelScope() == ChannelScope.GLOBAL
                        || message.routeKind() == RouteKind.BROADCAST && message.channelId().equals("broadcast"))) {
                    webhook.broadcast(message, config, "");
                } else if (message.routeKind() == RouteKind.SERVER_BROADCAST && route.serverBroadcasts()
                        || alert && route.broadcasts()) {
                    String matched = servers.stream().filter(server -> route.servers().contains(server.toLowerCase(Locale.ROOT)))
                            .distinct().collect(Collectors.joining(", "));
                    if (!matched.isEmpty()) {
                        webhook.broadcast(message, config, matched);
                    }
                }
            });
        };
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (worker != null) {
            worker.shutdownNow();
        }
        webhooks.values().forEach(DiscordWebhook::close);
        if (bot != null) {
            bot.close();
        }
    }
}
