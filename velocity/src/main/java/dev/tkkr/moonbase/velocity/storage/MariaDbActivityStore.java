package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.utility.PlayerActivity;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import org.slf4j.Logger;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
    record Row(UUID id, String name, String server, long seen, boolean online, boolean hidden, UUID token) {
    }

    /** The parts of a stored record that decide whether {@link Row} replaces it. */
    record Stored(UUID token, boolean online, long seen) {
    }

    private record Entry(String name, String server, long seen, boolean online, boolean hidden) {
    }

    private record Batch(Map<UUID, Map<String, Long>> playtime, List<Row> rows) {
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

        Session(String name, String server, Object session, UUID token, Instant started, boolean hidden) {
            this.name = name;
            this.server = server;
            this.session = session;
            this.token = token;
            this.started = started;
            this.hidden = hidden;
        }
    }

    @FunctionalInterface
    private interface SqlSupplier<T> {
        T get() throws SQLException;
    }

    private final DataSource dataSource;
    private final Clock clock;
    private final Logger logger;
    private final String activityTable;
    private final String playtimeTable;
    private final ThreadPoolExecutor executor;
    private final AtomicBoolean queued = new AtomicBoolean();
    private final Map<UUID, Session> sessions = new HashMap<>();
    /** Time settled from sessions but not yet added to the database. */
    private final Map<UUID, Map<String, Long>> unsaved = new HashMap<>();
    /** Connected players whose record needs writing. */
    private final Set<UUID> dirty = new HashSet<>();
    /** Ended sessions not yet written. */
    private final Map<UUID, Row> departures = new HashMap<>();
    private boolean failing;

    /**
     * Opens the store and imports {@code legacy}, the activity file of a proxy that used file storage, renaming it
     * once its records are saved.
     */
    public MariaDbActivityStore(DataSource dataSource, AppConfig.MariaDb config, Path legacy, Clock clock,
                                Logger logger) throws SQLException, IOException {
        this.dataSource = dataSource;
        this.clock = clock;
        this.logger = logger;
        activityTable = MariaDbSocialRepository.table(config.tablePrefix + "_player_activity");
        playtimeTable = MariaDbSocialRepository.table(config.tablePrefix + "_playtime");
        initializeSchema();
        importLegacy(legacy);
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
                        player_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        server VARCHAR(128) NOT NULL,
                        millis BIGINT NOT NULL,
                        PRIMARY KEY (player_id, server)
                    ) ENGINE=InnoDB
                    """.formatted(playtimeTable));
        }
    }

    private void importLegacy(Path legacy) throws SQLException, IOException {
        if (legacy == null || Files.notExists(legacy)) {
            return;
        }
        List<PlayerActivity.View> views = new PlayerActivity(legacy, clock).all();
        Map<UUID, Map<String, Long>> playtime = new HashMap<>();
        List<Row> rows = new ArrayList<>();
        for (PlayerActivity.View view : views) {
            playtime.put(view.id(), view.serverMillis());
            rows.add(new Row(view.id(), view.name(), view.server(), view.lastSeen().toEpochMilli(), false, false,
                    UUID.randomUUID()));
        }
        write(new Batch(playtime, rows));
        Path imported = StorageFiles.retire(legacy);
        logger.info("Imported {} player activity records from {} into MariaDB and renamed the file to {}",
                views.size(), legacy.getFileName(), imported.getFileName());
    }

    @Override
    public void connect(UUID id, String name, String server, Object session) {
        synchronized (this) {
            Session current = sessions.get(id);
            boolean same = current != null && current.session == session;
            if (same && current.server.equals(server)) {
                return;
            }
            Instant now = clock.instant();
            if (current != null) {
                settle(id, current, now);
            }
            sessions.put(id, new Session(name, server, session, same ? current.token : UUID.randomUUID(), now,
                    same && current.hidden));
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
    public void hidden(UUID id, boolean hidden) {
        synchronized (this) {
            Session current = sessions.get(id);
            if (current == null || current.hidden == hidden) {
                return;
            }
            current.hidden = hidden;
            dirty.add(id);
        }
        requestFlush();
    }

    @Override
    public CompletionStage<Lookup> find(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        return supply(() -> {
            UUID id = localId(key);
            try (Connection connection = dataSource.getConnection()) {
                if (id == null) {
                    id = storedId(connection, key);
                }
                return id == null ? null : load(connection, id);
            }
        });
    }

    @Override
    public CompletionStage<Lookup> find(UUID id) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                return load(connection, id);
            }
        });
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
            executor.execute(this::flush);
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
        departures.put(id, new Row(id, session.name, session.server, now.toEpochMilli(), false, false, session.token));
    }

    private void settle(UUID id, Session session, Instant now) {
        long elapsed = elapsed(session, now);
        if (elapsed > 0) {
            unsaved.computeIfAbsent(id, ignored -> new HashMap<>()).merge(session.server, elapsed, Long::sum);
        }
        session.started = now;
    }

    private static long elapsed(Session session, Instant now) {
        return Math.max(0, Duration.between(session.started, now).toMillis());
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

    private void flush() {
        Batch batch;
        synchronized (this) {
            batch = drain(clock.instant());
        }
        if (batch.empty()) {
            return;
        }
        try {
            write(batch);
            synchronized (this) {
                if (failing) {
                    failing = false;
                    logger.info("Moonbase is saving player activity to MariaDB again");
                }
            }
        } catch (SQLException | RuntimeException failure) {
            boolean first;
            synchronized (this) {
                restore(batch);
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
                        session.token));
            }
        }
        dirty.clear();
        return new Batch(playtime, rows);
    }

    private void restore(Batch batch) {
        batch.playtime().forEach((id, totals) -> totals.forEach((server, millis) ->
                unsaved.computeIfAbsent(id, ignored -> new HashMap<>()).merge(server, millis, Long::sum)));
        for (Row row : batch.rows()) {
            if (sessions.containsKey(row.id())) {
                dirty.add(row.id());
            } else if (!row.online()) {
                departures.putIfAbsent(row.id(), row);
            }
        }
    }

    private void write(Batch batch) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                addPlaytime(connection, batch.playtime());
                List<Row> rows = new ArrayList<>(batch.rows());
                // A consistent lock order keeps two proxies saving the same players from deadlocking.
                rows.sort(Comparator.comparing(row -> row.id().toString()));
                for (Row row : rows) {
                    if (replaces(stored(connection, row.id()), row)) {
                        upsert(connection, row);
                    }
                }
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    failure.addSuppressed(rollback);
                }
                throw failure;
            }
        }
    }

    private void addPlaytime(Connection connection, Map<UUID, Map<String, Long>> playtime) throws SQLException {
        if (playtime.isEmpty()) {
            return;
        }
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO %s (player_id, server, millis) VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE millis = millis + VALUE(millis)
                """.formatted(playtimeTable))) {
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

    private Stored stored(Connection connection, UUID id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT session_token, online, last_seen FROM " + activityTable + " WHERE player_id = ? FOR UPDATE")) {
            statement.setString(1, id.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? new Stored(UUID.fromString(result.getString(1)), result.getBoolean(2),
                        result.getLong(3)) : null;
            }
        }
    }

    private void upsert(Connection connection, Row row) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO %s (player_id, username, name_key, server, last_seen, online, hidden, session_token)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    username = VALUE(username), name_key = VALUE(name_key), server = VALUE(server),
                    last_seen = VALUE(last_seen), online = VALUE(online), hidden = VALUE(hidden),
                    session_token = VALUE(session_token)
                """.formatted(activityTable))) {
            statement.setString(1, row.id().toString());
            statement.setString(2, row.name());
            statement.setString(3, row.name().toLowerCase(Locale.ROOT));
            statement.setString(4, row.server());
            statement.setLong(5, row.seen());
            statement.setBoolean(6, row.online());
            statement.setBoolean(7, row.hidden());
            statement.setString(8, row.token().toString());
            statement.executeUpdate();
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
        Entry record = null;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT username, server, last_seen, online, hidden FROM " + activityTable + " WHERE player_id = ?")) {
            statement.setString(1, id.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (result.next()) {
                    record = new Entry(result.getString(1), result.getString(2), result.getLong(3),
                            result.getBoolean(4), result.getBoolean(5));
                }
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
        return merge(id, record, totals);
    }

    /** Adds this proxy's unsaved time and live sessions to a stored record. */
    private synchronized Lookup merge(UUID id, Entry record, Map<String, Long> totals) {
        Instant now = clock.instant();
        Map<String, Long> merged = new HashMap<>(totals);
        unsaved.getOrDefault(id, Map.of()).forEach((server, millis) -> merged.merge(server, millis, Long::sum));
        Session session = sessions.get(id);
        if (session != null) {
            merged.merge(session.server, elapsed(session, now), Long::sum);
            return new Lookup(new PlayerActivity.View(id, session.name, session.server, now, true,
                    Map.copyOf(merged)), false);
        }
        Row departure = departures.get(id);
        if (departure != null) {
            return new Lookup(new PlayerActivity.View(id, departure.name(), departure.server(),
                    Instant.ofEpochMilli(departure.seen()), false, Map.copyOf(merged)), false);
        }
        if (record == null) {
            return null;
        }
        boolean online = record.online() && record.seen() >= now.toEpochMilli() - STALE_MILLIS;
        return new Lookup(new PlayerActivity.View(id, record.name(), record.server(), Instant.ofEpochMilli(record.seen()),
                online, Map.copyOf(merged)), online && record.hidden());
    }

    private <T> CompletionStage<T> supply(SqlSupplier<T> supplier) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return supplier.get();
                } catch (SQLException failure) {
                    throw new CompletionException(failure);
                }
            }, executor);
        } catch (RejectedExecutionException failure) {
            return CompletableFuture.failedFuture(new IllegalStateException("MariaDB activity queue is full", failure));
        }
    }
}
