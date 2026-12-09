package dev.tkkr.apolune.utility;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

public final class TeleportPreferences {
    private record Preference(boolean autoAccept, boolean enabled) {
    }

    private static final Preference DEFAULT = new Preference(false, true);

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
            throw new IOException("Unable to read Apolune teleport preferences at " + path, malformed);
        }
    }

    public boolean autoAccept(UUID player) {
        return players.getOrDefault(player, DEFAULT).autoAccept();
    }

    public boolean allowsTeleport(UUID player) {
        return players.getOrDefault(player, DEFAULT).enabled();
    }

    public synchronized boolean update(UUID player, boolean automatic, Boolean requested) throws IOException {
        Preference current = players.getOrDefault(player, DEFAULT);
        boolean next = requested == null ? !(automatic ? current.autoAccept() : current.enabled()) : requested;
        Preference replacement = automatic ? new Preference(next, current.enabled()) : new Preference(current.autoAccept(), next);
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
                data.store(writer, "Apolune teleport preferences");
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            players = Map.copyOf(updated);
        } finally {
            Files.deleteIfExists(temporary);
        }
        return next;
    }
}
