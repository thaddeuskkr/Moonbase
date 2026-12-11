package dev.tkkr.moonbase.utility;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Sends a standalone server's scheduled announcements. Each platform calls {@link #tick()} on its game thread about
 * once a second; the announcer decides when an announcement is due from the configured interval. A reload that
 * shortens the interval takes effect from the next tick, and one that enables announcements waits a full interval.
 */
public final class StandaloneAnnouncer<P> {
    private final UtilityCommands.Platform<P> platform;
    private final Supplier<Announcements> settings;
    private final Clock clock;
    private final Announcer announcer = new Announcer();
    private Instant due;

    public StandaloneAnnouncer(UtilityCommands.Platform<P> platform, Supplier<Announcements> settings, Clock clock) {
        this.platform = platform;
        this.settings = settings;
        this.clock = clock;
    }

    public void tick() {
        Announcements current = settings.get();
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
        List<P> players = platform.players();
        if (players.isEmpty() || players.size() < current.minimumPlayers()) {
            return;
        }
        Announcements.Entry entry = announcer.next(current, ignored -> true);
        if (entry == null) {
            return;
        }
        String online = Integer.toString(players.size());
        for (P player : players) {
            Map<String, String> values = Map.of("player", platform.name(player), "online", online, "server", "");
            for (String line : entry.lines()) {
                platform.message(player, "", entry.render(current, line), values);
            }
        }
    }
}
