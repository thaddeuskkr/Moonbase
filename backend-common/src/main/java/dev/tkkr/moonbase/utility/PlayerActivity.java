package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.service.AtomicFiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

/** Tracks time spent connected to a game server, splitting sessions on backend changes. */
public final class PlayerActivity {
    public record View(UUID id, String name, String server, Instant lastSeen, boolean online,
                       Map<String, Long> serverMillis, boolean hidden, View lastVisible, Map<String, Long> days,
                       PlayerStats stats) {
        public View(UUID id, String name, String server, Instant lastSeen, boolean online,
                    Map<String, Long> serverMillis, boolean hidden, View lastVisible, Map<String, Long> days) {
            this(id, name, server, lastSeen, online, serverMillis, hidden, lastVisible, days, null);
        }

        public View {
            days = days == null ? Map.of() : Map.copyOf(days);
        }

        public View(UUID id, String name, String server, Instant lastSeen, boolean online,
                    Map<String, Long> serverMillis, boolean hidden, View lastVisible) {
            this(id, name, server, lastSeen, online, serverMillis, hidden, lastVisible, Map.of());
        }

        /** Returns only activity visible before vanish, or null if there was no public session. */
        public View offline() {
            return hidden ? lastVisible : new View(id, name, server, lastSeen, false, serverMillis, false, null, days, stats);
        }

        /** Select the logout record without exposing an online player's current backend. */
        public View logout(boolean connected, boolean canSee) {
            if (hidden && !canSee) return lastVisible;
            return connected || online ? null : this;
        }

        public long totalMillis() {
            return millis(serverMillis, null);
        }

        /** A change in server name capitalization must not split the displayed playtime. */
        public Map<String, Long> serverTotals() {
            var totals = new java.util.TreeMap<String, Long>(String.CASE_INSENSITIVE_ORDER);
            serverMillis.forEach((server, time) -> totals.merge(server, time, Long::sum));
            return totals;
        }
    }

    /** A player's place on the playtime leaderboard, counting from 1. */
    public record Ranked(int rank, UUID id, String name, long millis) {
    }

    /**
     * One page of the playtime leaderboard. {@code server} is the recorded spelling of the server the board covers,
     * or null for total playtime; {@code total} counts every ranked player; {@code self} is the requesting player's
     * place, or null when they have no playtime there.
     */
    public record Ranking(String server, int total, java.util.List<Ranked> entries, Ranked self) {
        public Ranking {
            entries = java.util.List.copyOf(entries);
        }
    }

    /** Orders the leaderboard: most playtime first, ties by player ID so every proxy agrees. */
    public static final java.util.Comparator<Map.Entry<UUID, Long>> LEADERBOARD =
            Map.Entry.<UUID, Long>comparingByValue().reversed()
                    .thenComparing(entry -> entry.getKey().toString());

    /**
     * Returns a player's playtime on {@code server}, matched without regard to case, or in total when it is null.
     */
    public static long millis(View view, String server) {
        return millis(view.serverMillis(), server);
    }

    private static long millis(Map<String, Long> totals, String server) {
        long sum = 0;
        for (var entry : totals.entrySet()) {
            if (server == null || server.equalsIgnoreCase(entry.getKey())) sum += entry.getValue();
        }
        return sum;
    }

    /** Builds a leaderboard from an existing collection of activity records. */
    public static Ranking rank(java.util.Collection<View> views, String server, int offset, int limit, UUID self) {
        var board = new Board(server, null);
        views.forEach(board::add);
        return board.page(offset, limit, self);
    }

    private static final class Board {
        final Map<UUID, Long> scores = new HashMap<>();
        final Map<UUID, String> names = new HashMap<>();
        final PlaytimePeriod.Window window;
        String server;

        Board(String server, PlaytimePeriod.Window window) {
            this.server = server;
            this.window = window;
        }

        void add(View view) {
            add(view.id(), view.name(), view.serverMillis(), view.days());
        }

        void add(UUID id, String name, Map<String, Long> totals, Map<String, Long> days) {
            long score = window == null ? millis(totals, server) : window.millis(days);
            if (score <= 0) {
                scores.remove(id);
                names.remove(id);
                return;
            }
            if (scores.isEmpty() && server != null && window == null) {
                server = totals.keySet().stream().filter(server::equalsIgnoreCase).findFirst().orElse(server);
            }
            scores.put(id, score);
            names.put(id, name);
        }

        Ranking page(int offset, int limit, UUID self) {
            var order = scores.entrySet().stream().sorted(LEADERBOARD).toList();
            java.util.List<Ranked> page = new java.util.ArrayList<>();
            Ranked own = null;
            for (int index = 0; index < order.size(); index++) {
                var entry = order.get(index);
                boolean onPage = index >= offset && index - offset < limit;
                boolean mine = entry.getKey().equals(self);
                if (!onPage && !mine) continue;
                Ranked ranked = new Ranked(index + 1, entry.getKey(), names.get(entry.getKey()), entry.getValue());
                if (onPage) page.add(ranked);
                if (mine) own = ranked;
            }
            return new Ranking(server, order.size(), page, own);
        }
    }

    private static final class Entry {
        final Map<String, Long> totals = new HashMap<>();
        final Map<String, Long> days = new HashMap<>();
        String name;
        String server;
        Instant lastSeen;
        Instant started;
        Object session;
        boolean hidden;
        View lastVisible;
        PlayerStats stats;
    }

    private final Clock clock;
    private final Path file;
    private final Map<UUID, Entry> entries = new HashMap<>();
    private final Map<String, UUID> names = new HashMap<>();
    private final Object writeLock = new Object();
    private boolean dirty;
    private Instant nextPrune = Instant.MIN;

    public PlayerActivity(Path file, Clock clock) throws IOException {
        this.file = file;
        this.clock = clock;
        if (Files.notExists(file)) {
            return;
        }
        Properties data = new Properties();
        Map<UUID, Entry> snapshots = new HashMap<>();
        try (var reader = Files.newBufferedReader(file)) {
            data.load(reader);
            for (String key : data.stringPropertyNames()) {
                int separator = key.indexOf('.');
                UUID id = UUID.fromString(key.substring(0, separator));
                String field = key.substring(separator + 1);
                String value = data.getProperty(key);
                Entry entry = entries.computeIfAbsent(id, ignored -> new Entry());
                if (field.startsWith("visible.")) {
                    entry = snapshots.computeIfAbsent(id, ignored -> new Entry());
                    field = field.substring("visible.".length());
                }
                switch (field) {
                    case "stats" -> entry.stats = PlayerStats.decode(value);
                    case "hidden" -> entry.hidden = Boolean.parseBoolean(value);
                    case "name" -> entry.name = value;
                    case "server" -> entry.server = value;
                    case "seen" -> entry.lastSeen = Instant.ofEpochMilli(Long.parseLong(value));
                    default -> {
                        if (field.startsWith("day.")) {
                            entry.days.put(java.time.LocalDate.parse(field.substring(4)).toString(), Long.parseLong(value));
                        } else if (field.startsWith("time.")) {
                            long millis = Long.parseLong(value);
                            if (millis < 0) {
                                throw new IllegalArgumentException("negative playtime");
                            }
                            entry.totals.put(field.substring("time.".length()), millis);
                        }
                    }
                }
            }
            entries.forEach((id, entry) -> {
                if (entry.name == null || entry.server == null || entry.lastSeen == null) {
                    throw new IllegalArgumentException("incomplete activity record");
                }
                Entry snapshot = snapshots.get(id);
                if (snapshot != null) {
                    entry.lastVisible = new View(id, snapshot.name, snapshot.server, snapshot.lastSeen, false,
                            Map.copyOf(snapshot.totals), false, null, snapshot.days, snapshot.stats);
                }
                names.merge(key(entry.name), id, (first, second) ->
                        entries.get(first).lastSeen.isAfter(entries.get(second).lastSeen) ? first : second);
            });
            pruneDays(clock.instant());
        } catch (RuntimeException malformed) {
            throw new IOException("Unable to read player activity at " + file, malformed);
        }
    }

    public void connect(UUID id, String name, String server, Object session) {
        connect(id, name, server, session, false);
    }

    public synchronized void connect(UUID id, String name, String server, Object session, boolean hidden) {
        Entry entry = entries.computeIfAbsent(id, ignored -> new Entry());
        if (entry.session == session && server.equals(entry.server)) {
            return;
        }
        Instant now = clock.instant();
        if (entry.session != session) {
            // A replacement login can arrive before the old disconnect.
            if (entry.session != null) finish(entry, now);
            entry.lastVisible = hidden && entry.name != null ? view(id, entry, now).offline() : null;
            entry.hidden = hidden;
        } else {
            settle(entry, now);
        }
        if (entry.name != null) {
            names.remove(key(entry.name), id);
        }
        names.put(key(name), id);
        entry.name = name;
        if (!server.equals(entry.server)) entry.stats = null;
        entry.server = server;
        entry.lastSeen = now;
        entry.started = now;
        entry.session = session;
        dirty = true;
    }

    public synchronized void sample(UUID id, Object session, String server, PlayerStats stats) {
        Entry entry = entries.get(id);
        if (entry == null || entry.session != session || entry.hidden || !server.equals(entry.server)) return;
        entry.stats = stats;
    }

    /** Freeze the public logout record while continuing to account for the real session. */
    public synchronized void hidden(UUID id, boolean hidden) {
        Entry entry = entries.get(id);
        if (entry == null || entry.session == null || entry.hidden == hidden) {
            return;
        }
        entry.lastVisible = hidden ? find(id).offline() : null;
        entry.hidden = hidden;
        dirty = true;
    }

    public synchronized void disconnect(UUID id, Object session) {
        Entry entry = entries.get(id);
        if (entry == null || entry.session != session) {
            return;
        }
        finish(entry, clock.instant());
    }

    Instant now() {
        return clock.instant();
    }

    public synchronized View find(String name) {
        return find(names.get(key(name)));
    }

    /** Prune inactive and frozen records too, at most once a UTC day. */
    private void pruneDays(Instant now) {
        if (now.isBefore(nextPrune)) return;
        nextPrune = now.truncatedTo(java.time.temporal.ChronoUnit.DAYS).plus(Duration.ofDays(1));
        String cutoff = PlaytimePeriod.oldestDay(now);
        for (Entry entry : entries.values()) {
            dirty |= entry.days.keySet().removeIf(day -> day.compareTo(cutoff) < 0);
            View visible = entry.lastVisible;
            if (visible == null || visible.days().isEmpty()) continue;
            var days = new HashMap<>(visible.days());
            if (days.keySet().removeIf(day -> day.compareTo(cutoff) < 0)) {
                entry.lastVisible = new View(visible.id(), visible.name(), visible.server(), visible.lastSeen(),
                        false, visible.serverMillis(), false, null, days, visible.stats());
                dirty = true;
            }
        }
    }

    public synchronized View find(UUID id) {
        Instant now = clock.instant();
        pruneDays(now);
        Entry entry = entries.get(id);
        return entry == null ? null : view(id, entry, now);
    }

    private static View view(UUID id, Entry entry, Instant now) {
        Map<String, Long> totals = new HashMap<>(entry.totals);
        Map<String, Long> days = new HashMap<>(entry.days);
        boolean online = entry.started != null;
        if (online) {
            PlaytimePeriod.add(days, entry.started, now);
            totals.merge(entry.server, PlaytimePeriod.elapsed(entry.started, now), Long::sum);
        }
        return new View(id, entry.name, entry.server, online ? now : entry.lastSeen, online,
                Map.copyOf(totals), entry.hidden, entry.lastVisible, days, entry.stats);
    }

    /** Returns every recorded player, for importing this file into another store. */
    public synchronized java.util.List<View> all() {
        return entries.keySet().stream().map(this::find).toList();
    }

    /** Returns a page of the playtime leaderboard, including time from current sessions. */
    public Ranking ranking(String server, int offset, int limit, UUID self) {
        Board board;
        // Copy only the public name and requested total. Sorting needs no lock or per-player history.
        synchronized (this) {
            Instant now = clock.instant();
            pruneDays(now);
            PlaytimePeriod period = PlaytimePeriod.of(server);
            board = new Board(server, period == null ? null : period.window(now));
            entries.forEach((id, entry) -> {
                if (entry.hidden) {
                    if (entry.lastVisible != null) board.add(entry.lastVisible);
                } else if (entry.started != null) {
                    board.add(view(id, entry, now));
                } else {
                    board.add(id, entry.name, entry.totals, entry.days);
                }
            });
        }
        return board.page(offset, limit, self);
    }

    public void flush() throws IOException {
        synchronized (writeLock) {
            Properties data = snapshot();
            if (data == null) {
                return;
            }
            try {
                AtomicFiles.store(file, data, "Moonbase player activity");
            } catch (IOException failure) {
                synchronized (this) {
                    dirty = true;
                }
                throw failure;
            }
        }
    }

    public void close() throws IOException {
        synchronized (this) {
            Instant now = clock.instant();
            entries.values().stream().filter(entry -> entry.started != null).forEach(entry -> finish(entry, now));
        }
        flush();
    }

    private synchronized Properties snapshot() {
        pruneDays(clock.instant());
        if (!dirty && entries.values().stream().noneMatch(entry -> entry.started != null)) {
            return null;
        }
        Instant now = clock.instant();
        Properties data = new Properties();
        entries.forEach((id, entry) -> {
            boolean online = entry.started != null;
            if (entry.hidden) {
                data.setProperty(id + ".hidden", "true");
                View visible = entry.lastVisible;
                if (visible != null) {
                    data.setProperty(id + ".visible.name", visible.name());
                    if (visible.stats() != null) data.setProperty(id + ".visible.stats", visible.stats().encode());
                    data.setProperty(id + ".visible.server", visible.server());
                    data.setProperty(id + ".visible.seen", Long.toString(visible.lastSeen().toEpochMilli()));
                    visible.days().forEach((day, millis) -> data.setProperty(id + ".visible.day." + day, millis.toString()));
                    visible.serverMillis().forEach((server, millis) ->
                            data.setProperty(id + ".visible.time." + server, millis.toString()));
                }
            }
            data.setProperty(id + ".name", entry.name);
            if (entry.stats != null) data.setProperty(id + ".stats", entry.stats.encode());
            data.setProperty(id + ".server", entry.server);
            data.setProperty(id + ".seen", Long.toString((online ? now : entry.lastSeen).toEpochMilli()));
            Map<String, Long> days = new HashMap<>(entry.days);
            if (online) {
                PlaytimePeriod.add(days, entry.started, now);
            }
            days.forEach((day, millis) -> data.setProperty(id + ".day." + day, millis.toString()));
            entry.totals.forEach((server, millis) -> data.setProperty(id + ".time." + server, millis.toString()));
            if (online) {
                data.setProperty(id + ".time." + entry.server,
                        Long.toString(entry.totals.getOrDefault(entry.server, 0L) + PlaytimePeriod.elapsed(entry.started, now)));
            }
        });
        dirty = false;
        return data;
    }

    private void finish(Entry entry, Instant now) {
        settle(entry, now);
        entry.lastSeen = now;
        entry.started = null;
        entry.session = null;
        dirty = true;
    }

    private static void settle(Entry entry, Instant now) {
        if (entry.started != null) {
            entry.totals.merge(entry.server, PlaytimePeriod.elapsed(entry.started, now), Long::sum);
            PlaytimePeriod.add(entry.days, entry.started, now);
        }
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
