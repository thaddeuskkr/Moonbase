package dev.tkkr.moonbase.velocity.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import dev.tkkr.moonbase.utility.PlayerStats;
import dev.tkkr.moonbase.utility.PlayerActivity;
import dev.tkkr.moonbase.utility.PlaytimePeriod;
import dev.tkkr.moonbase.utility.PlayerActivity.View;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import org.slf4j.Logger;

import javax.sql.DataSource;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Playtime and last-seen records shared by every proxy that uses the same MariaDB database.
 *
 * <p>Each proxy times the sessions of its own players in memory and adds the elapsed time to the database at every
 * checkpoint, so concurrent proxies never overwrite each other's totals. Each session carries a random token: a
 * proxy that ends a session only marks the player offline when the stored record still belongs to that session, so a
 * late disconnect cannot end a newer session on another proxy. A record whose proxy stopped checkpointing counts as
 * offline from its last checkpoint, which keeps downtime out of the totals.
 */
public final class MariaDbActivityStore implements ActivityStore {
    /** How long a record stays online without a checkpoint: three missed 30-second checkpoints. */
    static final long STALE_MILLIS = 90_000;

    /** A record as written: a heartbeat of a connected player, or the end of a session. */
    record Row(UUID id, String name, String server, long seen, boolean online, boolean hidden, UUID token, PlayerStats stats) {
        Row(UUID id, String name, String server, long seen, boolean online, boolean hidden, UUID token) {
            this(id, name, server, seen, online, hidden, token, null);
        }
    }

    /** The parts of a stored record that decide whether {@link Row} replaces it. */
    record Stored(UUID token, boolean online, long seen) {
    }

    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule());

    // At vanish, capture only time not yet in the database. A hidden join keeps the previous logout instead.
    private record Freeze(View delta) {
        View resolve(View stored) {
            if (delta == null) {
                return stored == null ? null : stored.offline();
            }
            Map<String, Long> days = new HashMap<>(delta.days());
            Map<String, Long> totals = new HashMap<>(delta.serverMillis());
            if (stored != null) {
                stored.days().forEach((day, millis) -> days.merge(day, millis, Long::sum));
                stored.serverMillis().forEach((server, millis) -> totals.merge(server, millis, Long::sum));
            }
            return new View(delta.id(), delta.name(), delta.server(), delta.lastSeen(), false,
                    Map.copyOf(totals), false, null, days, delta.stats());
        }
    }

    private record Batch(UUID id, Map<UUID, Map<String, Long>> playtime, Map<UUID, Map<String, Long>> days,
                         List<Row> rows, Map<UUID, Freeze> freezes) {
        boolean empty() {
            return playtime.isEmpty() && rows.isEmpty();
        }
    }

    private static final class Session {
        final String name;
        final String server;
        final Object session;
        final UUID token;
        Instant started;
        boolean hidden;
        PlayerStats stats;

        Session(String name, String server, Object session, UUID token, Instant started, boolean hidden) {
            this.name = name;
            this.server = server;
            this.session = session;
            this.token = token;
            this.started = started;
            this.hidden = hidden;
        }
    }

    private final DataSource dataSource;
    private final Clock clock;
    private final Logger logger;
    private final String activityTable;
    private final String playtimeTable;
    private final String daysTable;
    private Instant nextPrune = Instant.MIN;
    private final Map<UUID, Map<String, Long>> daily = new HashMap<>();
    private final String checkpointTable;
    // Only the single storage worker advances this writer, always resolving a failed commit before the next one.
    private final UUID writer = UUID.randomUUID();
    // A batch whose commit is unconfirmed. Lookups run on the same worker and count it as unsaved, so a batch that
    // keeps failing delays saving but never blocks reading.
    private Batch retry;
    private final ThreadPoolExecutor executor;
    private final AtomicBoolean queued = new AtomicBoolean();
    private final Map<UUID, Session> sessions = new HashMap<>();
    /** Time settled from sessions but not yet added to the database. */
    private final Map<UUID, Map<String, Long>> unsaved = new HashMap<>();
    /** Connected players whose record needs writing. */
    private final Set<UUID> dirty = new HashSet<>();
    /** Ended sessions not yet written. */
    private final Map<UUID, Row> departures = new HashMap<>();
    private final Map<UUID, Freeze> freezes = new HashMap<>();
    private boolean failing;

    public MariaDbActivityStore(DataSource dataSource, AppConfig.MariaDb config, Clock clock, Logger logger)
            throws SQLException {
        this.dataSource = dataSource;
        this.clock = clock;
        this.logger = logger;
        activityTable = MariaDbSocialRepository.table(config.tablePrefix + "_player_activity");
        daysTable = MariaDbSocialRepository.table(config.tablePrefix + "_playtime_days");
        playtimeTable = MariaDbSocialRepository.table(config.tablePrefix + "_playtime");
        checkpointTable = MariaDbSocialRepository.table(config.tablePrefix + "_activity_commits");
        initializeSchema();
        executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(config.maxQueuedOperations),
                Thread.ofPlatform().name("moonbase-activity-", 0).factory(), new ThreadPoolExecutor.AbortPolicy());
    }

    private void initializeSchema() throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        player_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        username VARCHAR(64) NOT NULL,
                        name_key VARCHAR(64) NOT NULL,
                        server VARCHAR(128) NOT NULL,
                        last_seen BIGINT NOT NULL,
                        online BOOLEAN NOT NULL,
                        hidden BOOLEAN NOT NULL DEFAULT FALSE,
                        session_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        PRIMARY KEY (player_id),
                        KEY idx_activity_name (name_key, last_seen)
                    ) ENGINE=InnoDB
                    """.formatted(activityTable));
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        writer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
                        batch_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL
                    ) ENGINE=InnoDB
                    """.formatted(checkpointTable));
            statement.executeUpdate("ALTER TABLE " + activityTable + " ADD COLUMN IF NOT EXISTS last_stats VARCHAR(128)");
            statement.executeUpdate("ALTER TABLE " + activityTable + " ADD COLUMN IF NOT EXISTS last_visible LONGTEXT");
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        player_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        server VARCHAR(128) NOT NULL,
                        millis BIGINT NOT NULL,
                        PRIMARY KEY (player_id, server)
                    ) ENGINE=InnoDB
                    """.formatted(playtimeTable));
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        player_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        day_key DATE NOT NULL,
                        millis BIGINT NOT NULL,
                        PRIMARY KEY (player_id, day_key),
                        KEY day_index (day_key)
                    ) ENGINE=InnoDB
                    """.formatted(daysTable));
        }
    }

    @Override
    public void connect(UUID id, String name, String server, Object session, boolean hidden) {
        synchronized (this) {
            Session current = sessions.get(id);
            boolean same = current != null && current.session == session;
            if (same && current.server.equals(server)) {
                return;
            }
            Instant now = clock.instant();
            if (same) {
                settle(id, current, now);
            } else if (current != null) {
                // A replacement login can arrive before the old disconnect.
                depart(id, current, now);
            }
            sessions.put(id, new Session(name, server, session, same ? current.token : UUID.randomUUID(), now,
                    same ? current.hidden : hidden));
            if (!same && hidden) {
                // A fast reconnect can arrive before the preceding public logout reaches MariaDB.
                Row logout = departures.get(id);
                if (logout != null && !logout.hidden()) {
                    freeze(id, logout.name(), logout.server(), Instant.ofEpochMilli(logout.seen()), logout.stats());
                } else {
                    freezes.putIfAbsent(id, new Freeze(null));
                }
            } else if (!same) {
                freezes.remove(id);
            }
            departures.remove(id);
            dirty.add(id);
        }
        requestFlush();
    }

    @Override
    public void disconnect(UUID id, Object session) {
        synchronized (this) {
            Session current = sessions.get(id);
            if (current == null || current.session != session) {
                return;
            }
            depart(id, current, clock.instant());
        }
        requestFlush();
    }

    @Override
    public synchronized void sample(UUID id, Object session, String server, PlayerStats stats) {
        Session current = sessions.get(id);
        if (current != null && current.session == session && !current.hidden && current.server.equals(server)) {
            current.stats = stats;
        }
    }

    @Override
    public void hidden(UUID id, boolean hidden) {
        synchronized (this) {
            Session current = sessions.get(id);
            if (current == null || current.hidden == hidden) {
                return;
            }
            if (hidden) {
                Instant now = clock.instant();
                settle(id, current, now);
                freeze(id, current.name, current.server, now, current.stats);
            } else {
                freezes.remove(id);
            }
            current.hidden = hidden;
            dirty.add(id);
        }
        requestFlush();
    }

    private void freeze(UUID id, String name, String server, Instant now, PlayerStats stats) {
        freezes.put(id, new Freeze(new View(id, name, server, now, false,
                Map.copyOf(unsaved.getOrDefault(id, Map.of())), false, null, daily.getOrDefault(id, Map.of()), stats)));
    }

    @Override
    public CompletionStage<Lookup> find(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        return supply(connection -> {
            UUID id = localId(key);
            if (id == null) {
                id = storedId(connection, key);
            }
            return id == null ? null : load(connection, id);
        });
    }

    @Override
    public CompletionStage<Lookup> find(UUID id) {
        return supply(connection -> load(connection, id));
    }

    /**
     * Ranks stored totals plus this proxy's unsaved and live time. Only this proxy's players have time the database
     * does not hold yet, and it only adds to their totals, so the database's top {@code offset + limit} players and
     * this proxy's players together hold every player on the requested page. Other proxies' players count from their
     * last checkpoint, at most 30 seconds old.
     */
    @Override
    public CompletionStage<PlayerActivity.Ranking> ranking(String server, int offset, int limit, UUID self) {
        String key = server == null ? null : server.toLowerCase(Locale.ROOT);
        return supply(connection -> {
            Instant now = clock.instant();
            var period = PlaytimePeriod.of(key);
            var filter = new RankingFilter(key, period == null ? null : period.window(now));
            Map<UUID, Long> pending;
            Map<UUID, String> localNames;
            String localSpelling;
            synchronized (this) {
                pending = pending(filter, now);
                localNames = localNames();
                localSpelling = period != null || key == null ? key : localSpelling(key);
            }
            Map<UUID, View> hidden = frozenRankings(connection);
            Set<UUID> excluded = new HashSet<>(pending.keySet());
            excluded.addAll(hidden.keySet());
            Map<UUID, Long> stored = storedTotals(connection, filter, union(pending.keySet(), self));
            Map<UUID, Long> merged = new HashMap<>();
            for (UUID id : pending.keySet()) {
                merged.put(id, stored.getOrDefault(id, 0L) + pending.get(id));
            }
            hidden.forEach((id, view) -> {
                long millis = view == null ? 0 : period == null ? PlayerActivity.millis(view, key)
                        : filter.window().millis(view.days());
                merged.put(id, millis);
                if (view != null) {
                    localNames.put(id, view.name());
                }
            });
            int total = Math.toIntExact(Math.min(Integer.MAX_VALUE, countStored(connection, filter, excluded)
                    + merged.values().stream().filter(millis -> millis > 0).count()));
            Map<UUID, Long> candidates = new HashMap<>(merged);
            if (offset < total) {
                topStored(connection, filter, (long) offset + limit + hidden.size()).forEach(candidates::putIfAbsent);
            }
            var order = candidates.entrySet().stream().filter(entry -> entry.getValue() > 0)
                    .sorted(PlayerActivity.LEADERBOARD).toList();
            List<Map.Entry<UUID, Long>> page = order.subList(Math.min(offset, order.size()),
                    (int) Math.min((long) offset + limit, order.size()));
            Long own = self == null ? null : merged.getOrDefault(self, stored.get(self));
            Set<UUID> named = new HashSet<>();
            page.forEach(entry -> named.add(entry.getKey()));
            if (own != null && own > 0) {
                named.add(self);
            }
            Map<UUID, String> names = new HashMap<>(storedNames(connection, named));
            names.putAll(localNames);
            List<PlayerActivity.Ranked> entries = new ArrayList<>();
            for (int index = 0; index < page.size(); index++) {
                var entry = page.get(index);
                entries.add(new PlayerActivity.Ranked(offset + index + 1, entry.getKey(),
                        names.getOrDefault(entry.getKey(), entry.getKey().toString()), entry.getValue()));
            }
            PlayerActivity.Ranked ranked = null;
            if (own != null && own > 0) {
                var mine = Map.entry(self, own);
                long ahead = merged.entrySet().stream().filter(entry -> !entry.getKey().equals(self)
                        && entry.getValue() > 0 && PlayerActivity.LEADERBOARD.compare(entry, mine) < 0).count();
                excluded.add(self);
                ahead += countAhead(connection, filter, excluded, self, own);
                ranked = new PlayerActivity.Ranked(Math.toIntExact(Math.min(Integer.MAX_VALUE, ahead + 1)), self,
                        names.getOrDefault(self, self.toString()), own);
            }
            String spelling = key == null ? null
                    : localSpelling != null ? localSpelling : storedSpelling(connection, key, server);
            return new PlayerActivity.Ranking(spelling, total, entries, ranked);
        });
    }

    /** A public leaderboard uses the same snapshot as /seen, including a pending vanish on this proxy. */
    private Map<UUID, View> frozenRankings(Connection connection) throws SQLException {
        Map<UUID, View> hidden = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT player_id, last_visible FROM " + activityTable + " WHERE hidden = TRUE");
             ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                String snapshot = rows.getString(2);
                hidden.put(UUID.fromString(rows.getString(1)), snapshot == null ? null : JSON.readValue(snapshot, View.class));
            }
        } catch (IOException failure) {
            throw new SQLException("Cannot decode public activity", failure);
        }
        Set<UUID> changed;
        synchronized (this) {
            changed = new HashSet<>(freezes.keySet());
            if (retry != null) {
                changed.addAll(retry.freezes().keySet());
            }
            hidden.keySet().removeIf(id -> sessions.containsKey(id) && !sessions.get(id).hidden);
        }
        for (UUID id : changed) {
            Lookup lookup = load(connection, id);
            if (lookup != null && lookup.hidden()) {
                hidden.put(id, lookup.view().lastVisible());
            }
        }
        return hidden;
    }

    private static Set<UUID> union(Set<UUID> ids, UUID extra) {
        Set<UUID> all = new HashSet<>(ids);
        if (extra != null) {
            all.add(extra);
        }
        return all;
    }

    /** Time this proxy has not saved yet, per player, on servers named {@code key} or on every server when null. */
    private Map<UUID, Long> pending(RankingFilter filter, Instant now) {
        String key = filter.key();
        Map<UUID, Long> pending = new HashMap<>();
        if (filter.window() != null) {
            for (var source : List.of(unconfirmedDays(), daily)) {
                source.forEach((id, days) -> pending.merge(id, filter.window().millis(days), Long::sum));
            }
            sessions.forEach((id, session) -> {
                Map<String, Long> days = new HashMap<>();
                PlaytimePeriod.add(days, session.started, now);
                pending.merge(id, filter.window().millis(days), Long::sum);
            });
            return pending;
        }
        for (Map<UUID, Map<String, Long>> source : List.of(unconfirmedPlaytime(), unsaved)) {
            source.forEach((id, totals) -> totals.forEach((server, millis) -> {
                if (key == null || server.toLowerCase(Locale.ROOT).equals(key)) {
                    pending.merge(id, millis, Long::sum);
                }
            }));
        }
        sessions.forEach((id, session) -> {
            if (key == null || session.server.toLowerCase(Locale.ROOT).equals(key)) {
                pending.merge(id, PlaytimePeriod.elapsed(session.started, now), Long::sum);
            }
        });
        return pending;
    }

    private Map<UUID, Map<String, Long>> unconfirmedDays() {
        return retry == null ? Map.of() : retry.days();
    }

    private Map<UUID, Map<String, Long>> unconfirmedPlaytime() {
        return retry == null ? Map.of() : retry.playtime();
    }

    /** The unconfirmed end of {@code id}'s last session, which lookups treat like a departure not yet written. */
    private Row unconfirmedDeparture(UUID id) {
        if (retry != null) {
            for (Row row : retry.rows()) {
                if (row.id().equals(id) && !row.online()) {
                    return row;
                }
            }
        }
        return null;
    }

    /** The current names of players this proxy knows about, which may be newer than the stored ones. */
    private Map<UUID, String> localNames() {
        Map<UUID, String> names = new HashMap<>();
        if (retry != null) {
            retry.rows().forEach(row -> names.put(row.id(), row.name()));
        }
        departures.forEach((id, row) -> names.put(id, row.name()));
        sessions.forEach((id, session) -> names.put(id, session.name));
        return names;
    }

    private String localSpelling(String key) {
        for (Session session : sessions.values()) {
            if (session.server.toLowerCase(Locale.ROOT).equals(key)) {
                return session.server;
            }
        }
        for (Map<String, Long> totals : java.util.stream.Stream.concat(unconfirmedPlaytime().values().stream(),
                unsaved.values().stream()).toList()) {
            for (String server : totals.keySet()) {
                if (server.toLowerCase(Locale.ROOT).equals(key)) {
                    return server;
                }
            }
        }
        return null;
    }

    private record RankingFilter(String key, PlaytimePeriod.Window window) {
        String clause(String prefix) {
            if (key == null) return "";
            return prefix + (window == null ? "LOWER(server) = ?" : "day_key BETWEEN ? AND ?");
        }

        int bind(PreparedStatement statement, int index) throws SQLException {
            if (window != null) {
                statement.setString(index++, window.start());
                statement.setString(index++, window.end());
            } else if (key != null) {
                statement.setString(index++, key);
            }
            return index;
        }
    }

    private String rankingTable(RankingFilter filter) {
        return filter.window() == null ? playtimeTable : daysTable;
    }

    private static String notIn(Set<UUID> ids) {
        return ids.isEmpty() ? "" : " AND player_id NOT IN (" + String.join(", ", java.util.Collections.nCopies(ids.size(), "?")) + ")";
    }

    private static int bindIds(PreparedStatement statement, int index, java.util.Collection<UUID> ids)
            throws SQLException {
        for (UUID id : ids) {
            statement.setString(index++, id.toString());
        }
        return index;
    }

    private Map<UUID, Long> storedTotals(Connection connection, RankingFilter filter, Set<UUID> ids) throws SQLException {
        Map<UUID, Long> totals = new HashMap<>();
        if (ids.isEmpty()) {
            return totals;
        }
        List<UUID> ordered = new ArrayList<>(ids);
        String sql = "SELECT player_id, SUM(millis) FROM " + rankingTable(filter) + " WHERE player_id IN ("
                + String.join(", ", java.util.Collections.nCopies(ordered.size(), "?")) + ")"
                + filter.clause(" AND ") + " GROUP BY player_id";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            filter.bind(statement, bindIds(statement, 1, ordered));
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    totals.put(UUID.fromString(result.getString(1)), result.getLong(2));
                }
            }
        }
        return totals;
    }

    /** Counts stored players with playtime, leaving out {@code excluded}, whose totals this proxy counts itself. */
    private long countStored(Connection connection, RankingFilter filter, Set<UUID> excluded) throws SQLException {
        List<UUID> ids = new ArrayList<>(excluded);
        String sql = "SELECT COUNT(*) FROM (SELECT player_id FROM " + rankingTable(filter) + filter.clause(" WHERE ")
                + " GROUP BY player_id HAVING SUM(millis) > 0) ranked WHERE 1 = 1" + notIn(excluded);
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bindIds(statement, filter.bind(statement, 1), ids);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getLong(1) : 0;
            }
        }
    }

    /** Returns the {@code limit} players with the most stored playtime, in leaderboard order. */
    private Map<UUID, Long> topStored(Connection connection, RankingFilter filter, long limit) throws SQLException {
        Map<UUID, Long> top = new HashMap<>();
        String sql = "SELECT player_id, SUM(millis) AS total FROM " + rankingTable(filter) + filter.clause(" WHERE ")
                + " GROUP BY player_id HAVING total > 0 ORDER BY total DESC, player_id ASC LIMIT ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            int index = filter.bind(statement, 1);
            statement.setLong(index, Math.min(limit, Integer.MAX_VALUE));
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    top.put(UUID.fromString(result.getString(1)), result.getLong(2));
                }
            }
        }
        return top;
    }

    /** Counts stored players, other than {@code excluded}, who rank ahead of {@code self} with {@code millis}. */
    private long countAhead(Connection connection, RankingFilter filter, Set<UUID> excluded, UUID self, long millis)
            throws SQLException {
        List<UUID> ids = new ArrayList<>(excluded);
        String sql = "SELECT COUNT(*) FROM (SELECT player_id, SUM(millis) AS total FROM " + rankingTable(filter)
                + filter.clause(" WHERE ") + " GROUP BY player_id) ranked WHERE (total > ? OR (total = ? AND player_id < ?))"
                + notIn(excluded);
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            int index = filter.bind(statement, 1);
            statement.setLong(index++, millis);
            statement.setLong(index++, millis);
            statement.setString(index++, self.toString());
            bindIds(statement, index, ids);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getLong(1) : 0;
            }
        }
    }

    private Map<UUID, String> storedNames(Connection connection, Set<UUID> ids) throws SQLException {
        Map<UUID, String> names = new HashMap<>();
        if (ids.isEmpty()) {
            return names;
        }
        List<UUID> ordered = new ArrayList<>(ids);
        try (PreparedStatement statement = connection.prepareStatement("SELECT player_id, username FROM "
                + activityTable + " WHERE player_id IN ("
                + String.join(", ", java.util.Collections.nCopies(ordered.size(), "?")) + ")")) {
            bindIds(statement, 1, ordered);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    names.put(UUID.fromString(result.getString(1)), result.getString(2));
                }
            }
        }
        return names;
    }

    private String storedSpelling(Connection connection, String key, String fallback) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT server FROM " + playtimeTable + " WHERE LOWER(server) = ? LIMIT 1")) {
            statement.setString(1, key);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getString(1) : fallback;
            }
        }
    }

    @Override
    public void checkpoint() {
        synchronized (this) {
            dirty.addAll(sessions.keySet());
        }
        requestFlush();
    }

    @Override
    public void close() {
        synchronized (this) {
            Instant now = clock.instant();
            new ArrayList<>(sessions.entrySet()).forEach(entry -> depart(entry.getKey(), entry.getValue(), now));
        }
        try {
            executor.execute(() -> {
                flush();
                if (retry == null) {
                    try (Connection connection = dataSource.getConnection();
                         PreparedStatement statement = connection.prepareStatement(
                                 "DELETE FROM " + checkpointTable + " WHERE writer_id = ?")) {
                        statement.setString(1, writer.toString());
                        statement.executeUpdate();
                    } catch (SQLException failure) {
                        logger.warn("Could not remove the Moonbase activity checkpoint marker", failure);
                    }
                }
            });
        } catch (RejectedExecutionException full) {
            logger.warn("Moonbase could not queue the final player activity save");
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.warn("Moonbase stopped waiting for MariaDB to save player activity");
                executor.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /** Reports whether {@code row} should replace {@code stored}, the record currently in the database. */
    static boolean replaces(Stored stored, Row row) {
        if (stored == null || stored.token().equals(row.token())) {
            return true;
        }
        if (row.online()) {
            return stored.seen() <= row.seen();
        }
        // The end of a session that no longer owns the record, such as a disconnect noticed after the player joined
        // another proxy. It only replaces an earlier offline record or one whose proxy stopped checkpointing.
        return stored.online() ? stored.seen() < row.seen() - STALE_MILLIS : stored.seen() <= row.seen();
    }

    private void depart(UUID id, Session session, Instant now) {
        settle(id, session, now);
        sessions.remove(id);
        dirty.remove(id);
        departures.put(id, new Row(id, session.name, session.server, now.toEpochMilli(), false, session.hidden, session.token, session.stats));
    }

    private void settle(UUID id, Session session, Instant now) {
        long elapsed = PlaytimePeriod.elapsed(session.started, now);
        if (elapsed > 0) {
            unsaved.computeIfAbsent(id, ignored -> new HashMap<>()).merge(session.server, elapsed, Long::sum);
            PlaytimePeriod.add(daily.computeIfAbsent(id, ignored -> new HashMap<>()), session.started, now);
        }
        session.started = now;
    }

    private void requestFlush() {
        if (!queued.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.execute(() -> {
                queued.set(false);
                flush();
            });
        } catch (RejectedExecutionException unavailable) {
            // A full queue or a closed store; the next checkpoint or close saves the pending work.
            queued.set(false);
        }
    }

    /** Run outside the retryable playtime transaction, bounding catch-up work per flush. */
    private void pruneDays(Instant now) {
        if (now.isBefore(nextPrune)) return;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "DELETE FROM " + daysTable + " WHERE day_key < ? LIMIT 4096")) {
            statement.setString(1, PlaytimePeriod.oldestDay(now));
            if (statement.executeUpdate() < 4096) {
                nextPrune = now.truncatedTo(java.time.temporal.ChronoUnit.DAYS).plus(Duration.ofDays(1));
            }
        } catch (SQLException failure) {
            nextPrune = now.plus(Duration.ofHours(1));
            logger.warn("Could not prune old daily playtime records", failure);
        }
    }

    private void flush() {
        try {
            retryPending();
            synchronized (this) {
                retry = drain(clock.instant());
            }
            if (!retry.empty()) {
                write(retry, false);
            }
            retry = null;
            pruneDays(clock.instant());
            synchronized (this) {
                if (failing) {
                    failing = false;
                    logger.info("Moonbase is saving player activity to MariaDB again");
                }
            }
        } catch (SQLException | RuntimeException failure) {
            boolean first;
            synchronized (this) {
                first = !failing;
                failing = true;
            }
            if (first) {
                logger.warn("Moonbase could not save player activity to MariaDB and will retry at the next checkpoint",
                        failure);
            }
        }
    }

    private Batch drain(Instant now) {
        sessions.forEach((id, session) -> settle(id, session, now));
        Map<UUID, Map<String, Long>> playtime = new HashMap<>();
        unsaved.forEach((id, totals) -> playtime.put(id, Map.copyOf(totals)));
        unsaved.clear();
        List<Row> rows = new ArrayList<>(departures.values());
        departures.clear();
        for (UUID id : dirty) {
            Session session = sessions.get(id);
            if (session != null) {
                rows.add(new Row(id, session.name, session.server, now.toEpochMilli(), true, session.hidden,
                        session.token, session.stats));
            }
        }
        dirty.clear();
        Batch batch = new Batch(UUID.randomUUID(), playtime, Map.copyOf(daily), rows, Map.copyOf(freezes));
        daily.clear();
        freezes.clear();
        return batch;
    }

    private void retryPending() throws SQLException {
        if (retry != null) {
            write(retry, true);
            retry = null;
        }
    }

    private boolean committed(Connection connection, UUID batch) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT batch_id FROM " + checkpointTable + " WHERE writer_id = ? FOR UPDATE")) {
            statement.setString(1, writer.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && batch.toString().equals(result.getString(1));
            }
        }
    }

    private void write(Batch batch, boolean retrying) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            MariaDbTransaction.run(connection, tx -> {
                // The marker commits atomically with the increments, even if the commit acknowledgement is lost.
                if (retrying && committed(tx, batch.id())) {
                    return null;
                }
                try (PreparedStatement marker = tx.prepareStatement("INSERT INTO " + checkpointTable
                        + " (writer_id, batch_id) VALUES (?, ?) ON DUPLICATE KEY UPDATE batch_id = VALUE(batch_id)")) {
                    marker.setString(1, writer.toString());
                    marker.setString(2, batch.id().toString());
                    marker.executeUpdate();
                }
                Map<UUID, String> snapshots = new HashMap<>();
                for (var entry : batch.freezes().entrySet()) {
                    UUID id = entry.getKey();
                    View visible = entry.getValue().resolve(read(tx, id));
                    try {
                        snapshots.put(id, JSON.writeValueAsString(visible));
                    } catch (IOException failure) {
                        throw new SQLException("Cannot encode public activity", failure);
                    }
                }
                addPlaytime(tx, batch.playtime(), playtimeTable, "server");
                addPlaytime(tx, batch.days(), daysTable, "day_key");
                List<Row> rows = new ArrayList<>(batch.rows());
                // A consistent lock order keeps two proxies saving the same players from deadlocking.
                rows.sort(Comparator.comparing(row -> row.id().toString()));
                for (int start = 0; start < rows.size(); start += 512) {
                    upsert(tx, rows.subList(start, Math.min(rows.size(), start + 512)), snapshots);
                }
                return null;
            });
        }
    }

    private void addPlaytime(Connection connection, Map<UUID, Map<String, Long>> playtime, String table, String column) throws SQLException {
        if (playtime.isEmpty()) {
            return;
        }
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO %s (player_id, %s, millis) VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE millis = millis + VALUE(millis)
                """.formatted(table, column))) {
            List<UUID> ids = new ArrayList<>(playtime.keySet());
            ids.sort(Comparator.comparing(UUID::toString));
            for (UUID id : ids) {
                for (var entry : playtime.get(id).entrySet()) {
                    statement.setString(1, id.toString());
                    statement.setString(2, entry.getKey());
                    statement.setLong(3, entry.getValue());
                    statement.addBatch();
                }
            }
            statement.executeBatch();
        }
    }

    private void upsert(Connection connection, List<Row> rows, Map<UUID, String> snapshots) throws SQLException {
        Map<UUID, Stored> stored = new HashMap<>();
        String parameters = String.join(", ", java.util.Collections.nCopies(rows.size(), "?"));
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT player_id, session_token, online, last_seen FROM " + activityTable
                        + " WHERE player_id IN (" + parameters + ") ORDER BY player_id FOR UPDATE")) {
            bindIds(statement, 1, rows.stream().map(Row::id).toList());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    stored.put(UUID.fromString(result.getString(1)), new Stored(UUID.fromString(result.getString(2)),
                            result.getBoolean(3), result.getLong(4)));
                }
            }
        }
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO %s (player_id, username, name_key, server, last_seen, online, hidden, session_token, last_visible, last_stats)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    username = VALUE(username), name_key = VALUE(name_key), server = VALUE(server),
                    last_seen = VALUE(last_seen), online = VALUE(online), hidden = VALUE(hidden),
                    session_token = VALUE(session_token), last_stats = VALUE(last_stats),
                    last_visible = IF(VALUE(hidden), COALESCE(VALUE(last_visible), last_visible), NULL)
                """.formatted(activityTable))) {
            for (Row row : rows) {
                if (!replaces(stored.get(row.id()), row)) {
                    continue;
                }
                statement.setString(1, row.id().toString());
                statement.setString(2, row.name());
                statement.setString(3, row.name().toLowerCase(Locale.ROOT));
                statement.setString(4, row.server());
                statement.setLong(5, row.seen());
                statement.setBoolean(6, row.online());
                statement.setBoolean(7, row.hidden());
                statement.setString(8, row.token().toString());
                statement.setString(9, snapshots.get(row.id()));
                statement.setString(10, row.stats() == null ? null : row.stats().encode());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private synchronized UUID localId(String key) {
        for (var entry : sessions.entrySet()) {
            if (entry.getValue().name.toLowerCase(Locale.ROOT).equals(key)) {
                return entry.getKey();
            }
        }
        for (Row departure : departures.values()) {
            if (departure.name().toLowerCase(Locale.ROOT).equals(key)) {
                return departure.id();
            }
        }
        if (retry != null) {
            for (Row row : retry.rows()) {
                if (row.name().toLowerCase(Locale.ROOT).equals(key)) {
                    return row.id();
                }
            }
        }
        return null;
    }

    private UUID storedId(Connection connection, String key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT player_id FROM " + activityTable + " WHERE name_key = ? ORDER BY last_seen DESC LIMIT 1")) {
            statement.setString(1, key);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? UUID.fromString(result.getString(1)) : null;
            }
        }
    }

    private Lookup load(Connection connection, UUID id) throws SQLException {
        return merge(id, read(connection, id));
    }

    private View read(Connection connection, UUID id) throws SQLException {
        String name;
        String server;
        Instant seen;
        boolean online;
        boolean hidden;
        View visible;
        PlayerStats stats;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT username, server, last_seen, online, hidden, last_visible, last_stats FROM " + activityTable
                        + " WHERE player_id = ?")) {
            statement.setString(1, id.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                name = result.getString(1);
                server = result.getString(2);
                seen = Instant.ofEpochMilli(result.getLong(3));
                online = result.getBoolean(4) && seen.toEpochMilli() >= clock.millis() - STALE_MILLIS;
                hidden = result.getBoolean(5);
                stats = PlayerStats.decode(result.getString(7));
                String snapshot = result.getString(6);
                visible = snapshot == null ? null : JSON.readValue(snapshot, View.class);
            } catch (IOException failure) {
                throw new SQLException("Cannot decode public activity", failure);
            }
        }
        Map<String, Long> totals = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT server, millis FROM " + playtimeTable + " WHERE player_id = ?")) {
            statement.setString(1, id.toString());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    totals.put(result.getString(1), result.getLong(2));
                }
            }
        }
        Map<String, Long> days = new HashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT day_key, millis FROM " + daysTable + " WHERE player_id = ? AND day_key >= ?")) {
            statement.setString(1, id.toString());
            statement.setString(2, PlaytimePeriod.oldestDay(clock.instant()));
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    days.put(result.getString(1), result.getLong(2));
                }
            }
        }
        return new View(id, name, server, seen, online, Map.copyOf(totals), hidden, visible, days, stats);
    }

    /** Adds this proxy's unsaved and unconfirmed time and live sessions to a stored record. */
    private synchronized Lookup merge(UUID id, View record) {
        Session session = sessions.get(id);
        Row departure = departures.get(id);
        if (session == null && departure == null) {
            departure = unconfirmedDeparture(id);
        }
        Map<String, Long> days = new HashMap<>(record == null ? Map.of() : record.days());
        for (var source : List.of(unconfirmedDays(), daily)) {
            source.getOrDefault(id, Map.of()).forEach((day, millis) -> days.merge(day, millis, Long::sum));
        }
        Map<String, Long> merged = new HashMap<>(record == null ? Map.of() : record.serverMillis());
        unconfirmedPlaytime().getOrDefault(id, Map.of())
                .forEach((server, millis) -> merged.merge(server, millis, Long::sum));
        unsaved.getOrDefault(id, Map.of()).forEach((server, millis) -> merged.merge(server, millis, Long::sum));
        if (session == null && departure == null) {
            return record == null ? null : new Lookup(new View(id, record.name(), record.server(), record.lastSeen(),
                    record.online(), Map.copyOf(merged), record.hidden(), record.lastVisible(), days, record.stats()));
        }
        Instant now = clock.instant();
        boolean hidden = session != null ? session.hidden : departure.hidden();
        View visible = null;
        if (hidden) {
            // A newer freeze replaces an unconfirmed one, except a hidden join, which keeps the earlier public record.
            Freeze pending = freezes.get(id);
            Freeze earlier = retry == null ? null : retry.freezes().get(id);
            Freeze effective = pending != null && (pending.delta() != null || earlier == null) ? pending : earlier;
            visible = effective != null ? effective.resolve(record) : record == null ? null : record.lastVisible();
        }
        if (session != null) {
            PlaytimePeriod.add(days, session.started, now);
            merged.merge(session.server, PlaytimePeriod.elapsed(session.started, now), Long::sum);
            return new Lookup(new View(id, session.name, session.server, now, true, Map.copyOf(merged),
                    hidden, visible, days, session.stats));
        }
        return new Lookup(new View(id, departure.name(), departure.server(), Instant.ofEpochMilli(departure.seen()),
                false, Map.copyOf(merged), hidden, visible, days, departure.stats()));
    }

    private <T> CompletionStage<T> supply(MariaDbTransaction<T> query) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try (Connection connection = dataSource.getConnection()) {
                    // A lost commit reply leaves the same time in both retry and the stored totals.
                    // The single worker can retire that batch without waiting for the next checkpoint.
                    if (retry != null && committed(connection, retry.id())) {
                        retry = null;
                    }
                    // Keep visibility, totals and ranks on the same repeatable-read snapshot.
                    return MariaDbTransaction.run(connection, query);
                } catch (SQLException failure) {
                    throw new CompletionException(failure);
                }
            }, executor);
        } catch (RejectedExecutionException failure) {
            return CompletableFuture.failedFuture(new IllegalStateException("MariaDB activity queue is full", failure));
        }
    }
}
