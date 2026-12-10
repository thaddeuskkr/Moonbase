package dev.tkkr.moonbase.utility;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
                       Map<String, Long> serverMillis) {
        public long totalMillis() {
            return serverMillis.values().stream().mapToLong(Long::longValue).sum();
        }
    }

    private static final class Entry {
        final Map<String, Long> totals = new HashMap<>();
        String name;
        String server;
        Instant lastSeen;
        Instant started;
        Object session;
    }

    private final Clock clock;
    private final Path file;
    private final Map<UUID, Entry> entries = new HashMap<>();
    private final Map<String, UUID> names = new HashMap<>();
    private final Object writeLock = new Object();
    private boolean dirty;

    public PlayerActivity(Path file, Clock clock) throws IOException {
        this.file = file;
        this.clock = clock;
        if (Files.notExists(file)) {
            return;
        }
        Properties data = new Properties();
        try (var reader = Files.newBufferedReader(file)) {
            data.load(reader);
            for (String key : data.stringPropertyNames()) {
                int separator = key.indexOf('.');
                UUID id = UUID.fromString(key.substring(0, separator));
                String field = key.substring(separator + 1);
                String value = data.getProperty(key);
                Entry entry = entries.computeIfAbsent(id, ignored -> new Entry());
                switch (field) {
                    case "name" -> entry.name = value;
                    case "server" -> entry.server = value;
                    case "seen" -> entry.lastSeen = Instant.ofEpochMilli(Long.parseLong(value));
                    default -> {
                        if (field.startsWith("time.")) {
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
                names.merge(key(entry.name), id, (first, second) ->
                        entries.get(first).lastSeen.isAfter(entries.get(second).lastSeen) ? first : second);
            });
        } catch (RuntimeException malformed) {
            throw new IOException("Unable to read player activity at " + file, malformed);
        }
    }

    public synchronized void connect(UUID id, String name, String server, Object session) {
        Entry entry = entries.computeIfAbsent(id, ignored -> new Entry());
        if (entry.session == session && server.equals(entry.server)) {
            return;
        }
        Instant now = clock.instant();
        settle(entry, now);
        if (entry.name != null) {
            names.remove(key(entry.name), id);
        }
        names.put(key(name), id);
        entry.name = name;
        entry.server = server;
        entry.lastSeen = now;
        entry.started = now;
        entry.session = session;
        dirty = true;
    }

    public synchronized void disconnect(UUID id, Object session) {
        Entry entry = entries.get(id);
        if (entry == null || entry.session != session) {
            return;
        }
        finish(entry, clock.instant());
    }

    public synchronized View find(String name) {
        return find(names.get(key(name)));
    }

    public synchronized View find(UUID id) {
        Entry entry = entries.get(id);
        if (entry == null) {
            return null;
        }
        Map<String, Long> totals = new HashMap<>(entry.totals);
        boolean online = entry.started != null;
        if (online) {
            totals.merge(entry.server, elapsed(entry, clock.instant()), Long::sum);
        }
        return new View(id, entry.name, entry.server, entry.lastSeen, online, Map.copyOf(totals));
    }

    /** Returns every recorded player, for importing this file into another store. */
    public synchronized java.util.List<View> all() {
        return entries.keySet().stream().map(this::find).toList();
    }

    public void flush() throws IOException {
        synchronized (writeLock) {
            Properties data = snapshot();
            if (data == null) {
                return;
            }
            try {
                write(data);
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
        if (!dirty && entries.values().stream().noneMatch(entry -> entry.started != null)) {
            return null;
        }
        Instant now = clock.instant();
        Properties data = new Properties();
        entries.forEach((id, entry) -> {
            boolean online = entry.started != null;
            data.setProperty(id + ".name", entry.name);
            data.setProperty(id + ".server", entry.server);
            data.setProperty(id + ".seen", Long.toString((online ? now : entry.lastSeen).toEpochMilli()));
            entry.totals.forEach((server, millis) -> data.setProperty(id + ".time." + server, millis.toString()));
            if (online) {
                data.setProperty(id + ".time." + entry.server,
                        Long.toString(entry.totals.getOrDefault(entry.server, 0L) + elapsed(entry, now)));
            }
        });
        dirty = false;
        return data;
    }

    private void write(Properties data) throws IOException {
        Path directory = file.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, ".activity-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                data.store(writer, "Moonbase player activity");
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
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
            entry.totals.merge(entry.server, elapsed(entry, now), Long::sum);
        }
    }

    private static long elapsed(Entry entry, Instant now) {
        return Math.max(0, Duration.between(entry.started, now).toMillis());
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
