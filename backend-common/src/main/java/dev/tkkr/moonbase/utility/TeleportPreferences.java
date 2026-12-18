package dev.tkkr.moonbase.utility;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

public final class TeleportPreferences {
    public static final int MAX_TRUSTED = 100;

    public record Preference(boolean autoAccept, boolean enabled, Set<UUID> trusted) {
        public Preference {
            trusted = Set.copyOf(trusted);
            if (trusted.size() > MAX_TRUSTED) {
                throw new IllegalArgumentException("Too many trusted players");
            }
        }

        public Preference(boolean autoAccept, boolean enabled) {
            this(autoAccept, enabled, Set.of());
        }

        public String description() {
            return !enabled ? "Blocked" : autoAccept ? "Auto-accept everyone"
                    : "Enabled · " + trusted.size() + " trusted visitors";
        }

        public Preference trust(UUID target, boolean allow) {
            var updated = new java.util.HashSet<>(trusted);
            if (allow) {
                updated.add(target);
            } else {
                updated.remove(target);
            }
            return new Preference(autoAccept, enabled, updated);
        }

        public String encodeTrusted() {
            return trusted.stream().map(UUID::toString).sorted().collect(java.util.stream.Collectors.joining(","));
        }

        public static Set<UUID> decodeTrusted(String value) {
            return value == null || value.isEmpty() ? Set.of() : java.util.Arrays.stream(value.split(","))
                    .map(UUID::fromString).collect(java.util.stream.Collectors.toUnmodifiableSet());
        }

        /** Per-player grants allow visits only. Never move the grantor to another player's location. */
        public boolean accepts(UUID requester, boolean here) {
            return enabled && (autoAccept || (!here && trusted.contains(requester)));
        }

        /** Applies a toggle of auto-accept or of teleport availability; {@code requested} null flips the setting. */
        public Preference toggle(boolean automatic, Boolean requested) {
            boolean next = requested == null ? !(automatic ? autoAccept : enabled) : requested;
            return automatic ? new Preference(next, enabled, trusted) : new Preference(autoAccept, next, trusted);
        }

        public boolean value(boolean automatic) {
            return automatic ? autoAccept : enabled;
        }
    }

    public static final Preference DEFAULT = new Preference(false, true);

    private final Path path;
    private volatile Map<UUID, Preference> players = Map.of();

    public TeleportPreferences(Path path) throws IOException {
        this.path = path;
        if (Files.notExists(path)) {
            return;
        }
        Properties data = new Properties();
        try (var reader = Files.newBufferedReader(path)) {
            data.load(reader);
            Map<UUID, Preference> loaded = new HashMap<>();
            for (String key : data.stringPropertyNames()) {
                UUID id = UUID.fromString(key);
                String[] fields = data.getProperty(key).split(":", 2);
                Preference value = switch (fields[0]) {
                    case "manual" -> DEFAULT;
                    case "auto" -> new Preference(true, true);
                    case "disabled" -> new Preference(false, false);
                    case "auto-disabled" -> new Preference(true, false);
                    default -> throw new IllegalArgumentException("Unknown teleport preference");
                };
                loaded.put(id, fields.length == 1 ? value
                        : new Preference(value.autoAccept(), value.enabled(), Preference.decodeTrusted(fields[1])));
            }
            players = Map.copyOf(loaded);
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Unable to read Moonbase teleport preferences at " + path, malformed);
        }
    }

    /** Returns every stored non-default preference, for importing this file into another store. */
    public Map<UUID, Preference> all() {
        return players;
    }

    public boolean autoAccept(UUID player) {
        return players.getOrDefault(player, DEFAULT).autoAccept();
    }

    public boolean allowsTeleport(UUID player) {
        return players.getOrDefault(player, DEFAULT).enabled();
    }

    public Preference get(UUID player) {
        return players.getOrDefault(player, DEFAULT);
    }

    public synchronized void trust(UUID player, UUID target, boolean allow) throws IOException {
        save(player, get(player).trust(target, allow));
    }

    public synchronized boolean update(UUID player, boolean automatic, Boolean requested) throws IOException {
        Preference current = players.getOrDefault(player, DEFAULT);
        Preference replacement = current.toggle(automatic, requested);
        save(player, replacement);
        return replacement.value(automatic);
    }

    private void save(UUID player, Preference replacement) throws IOException {
        if (replacement.equals(get(player))) {
            return;
        }
        Map<UUID, Preference> updated = new HashMap<>(players);
        if (replacement.equals(DEFAULT)) {
            updated.remove(player);
        } else {
            updated.put(player, replacement);
        }
        Properties data = new Properties();
        updated.forEach((id, preference) -> {
            String mode = preference.autoAccept() ? (preference.enabled() ? "auto" : "auto-disabled")
                    : preference.enabled() ? "manual" : "disabled";
            data.setProperty(id.toString(), preference.trusted().isEmpty() ? mode : mode + ":" + preference.encodeTrusted());
        });
        Path directory = path.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, ".teleport-preferences-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                data.store(writer, "Moonbase teleport preferences");
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            players = Map.copyOf(updated);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
