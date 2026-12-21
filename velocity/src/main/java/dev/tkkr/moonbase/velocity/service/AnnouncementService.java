package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.scheduler.ScheduledTask;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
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
    private final AdventureAlert<Player> bar = new AdventureAlert<>();
    private Alert alert;
    private long started;
    private boolean closed;

    public synchronized void alert(ApprovedMessage message, ResponseService responses) {
        if (closed || message.createdAt().toEpochMilli() < started) return;
        var next = Alert.parse(message.content().split(" ", 5), true);
        if (next == null) return;
        started = message.createdAt().toEpochMilli();
        alert = next;
        tickAlert();
        if (next.sends("chat")) {
            var line = responses.backend("alert-chat", "<gold><message></gold>",
                    ResponseService.text("message", next.title(next.seconds())));
            proxy.getAllPlayers().forEach(player -> player.sendMessage(line));
        }
    }

    private void tickAlert() {
        if (alert == null) return;
        var frame = alert.frame(clock.millis() - started);
        bar.update(frame, proxy.getAllPlayers());
        if (frame == null) alert = null;
    }

    public AnnouncementService(ProxyServer proxy, Object plugin, Logger logger, BiPredicate<Player, Player> canSee,
                               Announcements settings) {
        this.proxy = proxy;
        this.logger = logger;
        this.canSee = canSee;
        this.settings = settings;
        clock = Clock.systemUTC();
        task = proxy.getScheduler().buildTask(plugin, this::tick).delay(Duration.ofSeconds(1))
                .repeat(Duration.ofSeconds(1)).schedule();
    }

    /** Applies reloaded settings. A shorter interval takes effect from the next tick. */
    public void reconfigure(Announcements settings) {
        this.settings = settings;
    }

    private synchronized void tick() {
        try {
            tickAlert();
            Announcements current = settings;
            Instant now = clock.instant();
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
        alert = null;
        bar.update(null, java.util.List.of());
        task.cancel();
    }
}
