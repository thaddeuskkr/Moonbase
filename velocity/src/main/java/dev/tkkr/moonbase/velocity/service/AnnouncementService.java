package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.configuration.PlayerEnteredConfigurationEvent;
import com.velocitypowered.api.network.ProtocolState;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.scheduler.ScheduledTask;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.utility.ActiveAlerts;
import dev.tkkr.moonbase.utility.AdventureAlert;
import dev.tkkr.moonbase.utility.Alert;
import dev.tkkr.moonbase.utility.Announcements;
import dev.tkkr.moonbase.utility.Announcer;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.slf4j.Logger;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiPredicate;

/**
 * Sends the network's scheduled announcements from the proxy. An announcement limited to some servers goes only to
 * players connected to them, and one that nobody would receive is skipped in favor of the next.
 * {@code announcements.min-players} counts every player on this proxy.
 */
public final class AnnouncementService implements AutoCloseable {
    private final ProxyServer proxy;
    private final Logger logger;
    private final BiPredicate<Player, Player> canSee;
    private final Clock clock;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final Announcer announcer = new Announcer();
    private final ScheduledTask task;
    private volatile Announcements settings;
    private Instant due;
    private final AdventureAlert<Player> bars = new AdventureAlert<>();
    private final ActiveAlerts alerts;
    private Instant cleared = Instant.MIN;
    private final Map<String, Instant> cancelled = new HashMap<>();
    private boolean closed;

    public ActiveAlerts alerts() {
        return alerts;
    }

    // Velocity replays retained bars when play resumes. Detach targeted bars before that replay.
    @Subscribe
    public synchronized void enteredConfiguration(PlayerEnteredConfigurationEvent event) {
        bars.refresh(event.player());
    }

    @Subscribe
    public synchronized void connected(ServerPostConnectEvent event) {
        bars.refresh(event.getPlayer());
    }

    private static boolean receives(Player player, Alert alert) {
        return alert.servers().isEmpty() || player.getProtocolState() == ProtocolState.PLAY && alert.reaches(server(player));
    }

    public synchronized void alert(ApprovedMessage message, ResponseService responses) {
        if (closed || message.createdAt().isBefore(cleared)) return;
        var next = Alert.decode(message.content());
        if (next == null || !next.servers().equals(message.targetServers())) return;
        String id = Alert.id(message.messageId());
        if ("all".equals(next.stopId())) {
            cleared = message.createdAt();
        } else if (next.stopId() != null) {
            // Stop can arrive before the corresponding start. Retain IDs for the maximum delivery age.
            cancelled.put(next.stopId(), clock.instant().plusSeconds(300));
        } else if (cancelled.containsKey(id)) {
            return;
        }
        alerts.apply(id, next, message.createdAt());
        if (next.sends("chat")) {
            var line = responses.backend("alert-chat", "<gold><message></gold>",
                    ResponseService.text("message", next.title(next.seconds())));
            for (Player player : proxy.getAllPlayers()) {
                if (receives(player, next)) player.sendMessage(line);
            }
        }
    }

    public AnnouncementService(ProxyServer proxy, Object plugin, Logger logger, BiPredicate<Player, Player> canSee,
                               Announcements settings) {
        this.proxy = proxy;
        this.logger = logger;
        this.canSee = canSee;
        this.settings = settings;
        clock = Clock.systemUTC();
        alerts = new ActiveAlerts(clock, (id, alert, frame) ->
                bars.update(id, frame, proxy.getAllPlayers(), player -> receives(player, alert)));
        task = proxy.getScheduler().buildTask(plugin, this::tick).delay(Duration.ofSeconds(1))
                .repeat(Duration.ofSeconds(1)).schedule();
    }

    /** Applies reloaded settings. A shorter interval takes effect from the next tick. */
    public void reconfigure(Announcements settings) {
        this.settings = settings;
    }

    private synchronized void tick() {
        try {
            Instant now = clock.instant();
            cancelled.values().removeIf(expiry -> !expiry.isAfter(now));
            alerts.tick();
            Announcements current = settings;
            if (!current.enabled() || current.messages().isEmpty()) {
                due = null;
                return;
            }
            Instant next = now.plusSeconds(current.intervalSeconds());
            if (due == null || due.isAfter(next)) {
                due = next;
                return;
            }
            if (now.isBefore(due)) {
                return;
            }
            due = next;
            Collection<Player> players = proxy.getAllPlayers();
            if (players.isEmpty() || players.size() < current.minimumPlayers()) {
                return;
            }
            Announcements.Entry entry = announcer.next(current,
                    candidate -> players.stream().anyMatch(player -> candidate.reaches(server(player))));
            if (entry != null) {
                announce(current, entry, players);
            }
        } catch (RuntimeException failure) {
            logger.warn("Moonbase could not send a scheduled announcement", failure);
        }
    }

    private void announce(Announcements current, Announcements.Entry entry, Collection<Player> players) {
        boolean counts = entry.lines().stream().anyMatch(line -> entry.render(current, line).contains("<online>"));
        for (Player player : players) {
            String server = server(player);
            if (!entry.reaches(server)) {
                continue;
            }
            long online = counts ? players.stream().filter(other -> other == player || canSee.test(player, other))
                    .count() : 0;
            TagResolver values = TagResolver.resolver(
                    Placeholder.unparsed("player", player.getUsername()),
                    Placeholder.unparsed("server", server == null ? "" : server),
                    Placeholder.unparsed("online", Long.toString(online)));
            for (String line : entry.lines()) {
                player.sendMessage(miniMessage.deserialize(entry.render(current, line), values));
            }
        }
    }

    private static String server(Player player) {
        return player.getCurrentServer().map(ServerConnection::getServerInfo).map(info -> info.getName()).orElse(null);
    }

    @Override
    public synchronized void close() {
        closed = true;
        alerts.clear();
        cancelled.clear();
        task.cancel();
    }
}
