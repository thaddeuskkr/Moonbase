package dev.tkkr.moonbase.utility;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

public final class TeleportPreferences {
    public record Preference(boolean autoAccept, boolean enabled) {
        /** Applies a toggle of auto-accept or of teleport availability; {@code requested} null flips the setting. */
        public Preference toggle(boolean automatic, Boolean requested) {
            boolean next = requested == null ? !(automatic ? autoAccept : enabled) : requested;
            return automatic ? new Preference(next, enabled) : new Preference(autoAccept, next);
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
                Preference value = switch (data.getProperty(key)) {
                    case "auto" -> new Preference(true, true);
                    case "disabled" -> new Preference(false, false);
                    case "auto-disabled" -> new Preference(true, false);
                    default -> throw new IllegalArgumentException("Unknown teleport preference");
                };
                loaded.put(id, value);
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

    public synchronized boolean update(UUID player, boolean automatic, Boolean requested) throws IOException {
        Preference current = players.getOrDefault(player, DEFAULT);
        Preference replacement = current.toggle(automatic, requested);
        boolean next = replacement.value(automatic);
        if (replacement.equals(current)) {
            return next;
        }
        Map<UUID, Preference> updated = new HashMap<>(players);
        if (replacement.equals(DEFAULT)) {
            updated.remove(player);
        } else {
            updated.put(player, replacement);
        }
        Properties data = new Properties();
        updated.forEach((id, preference) -> data.setProperty(id.toString(),
                preference.autoAccept() ? (preference.enabled() ? "auto" : "auto-disabled") : "disabled"));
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
        return next;
    }
}
