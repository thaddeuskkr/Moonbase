package dev.tkkr.moonbase.velocity.discord;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.velocity.config.DiscordSettings;
import dev.tkkr.moonbase.velocity.delivery.VelocityDeliveryService;
import org.slf4j.Logger;

import java.net.URI;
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
    private DiscordBot bot;
    private Map<String, DiscordWebhook> webhooks = Map.of();
    private DiscordSettings settings;
    private boolean closed;

    public DiscordIntegration(ProxyServer proxy, VelocityDeliveryService delivery, Predicate<Player> hidden, Logger logger) {
        this.proxy = proxy;
        this.delivery = delivery;
        this.hidden = hidden;
        this.logger = logger;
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
            bot = new DiscordBot(proxy, delivery, hidden, logger, next);
        }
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
            config.webhooks().forEach((name, route) -> {
                var webhook = targets.get(name);
                if (message.routeKind() == RouteKind.CHANNEL && sender != null
                        && route.forwards(message.senderServerId(), message.channelId())) {
                    webhook.offer(message, sender.isOnlineMode(), config);
                } else if (message.routeKind() == RouteKind.BROADCAST && route.broadcasts()
                        && message.channelId().equals("broadcast")) {
                    webhook.broadcast(message, config, "");
                } else if (message.routeKind() == RouteKind.SERVER_BROADCAST && route.serverBroadcasts()) {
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
        webhooks.values().forEach(DiscordWebhook::close);
        if (bot != null) {
            bot.close();
        }
    }
}
