package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.utility.UtilityCommands.Position;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

public final class UtilityLocations {
    private final Path file;
    private Map<String, Position> positions = Map.of();

    public UtilityLocations(Path file) throws IOException {
        this.file = file;
        if (Files.notExists(file)) {
            return;
        }
        Properties data = new Properties();
        try (var input = Files.newBufferedReader(file)) {
            data.load(input);
        }
        Map<String, Position> loaded = new LinkedHashMap<>();
        try {
            for (String key : data.stringPropertyNames()) {
                loaded.put(key, Position.decode(data.getProperty(key)));
            }
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid destination coordinates in " + file, malformed);
        }
        positions = Map.copyOf(loaded);
    }

    Position get(String key) {
        return positions.get(key);
    }

    List<String> list(String prefix) {
        return positions.keySet().stream().filter(key -> key.startsWith(prefix))
                .map(key -> key.substring(prefix.length())).sorted().toList();
    }

    void put(String key, Position position) throws IOException {
        Map<String, Position> replacement = new LinkedHashMap<>(positions);
        replacement.put(key, position);
        save(replacement);
    }

    boolean remove(String key) throws IOException {
        if (!positions.containsKey(key)) {
            return false;
        }
        Map<String, Position> replacement = new LinkedHashMap<>(positions);
        replacement.remove(key);
        save(replacement);
        return true;
    }

    boolean rename(String source, String destination) throws IOException {
        if (!positions.containsKey(source) || positions.containsKey(destination)) {
            return false;
        }
        Map<String, Position> replacement = new LinkedHashMap<>(positions);
        replacement.put(destination, replacement.remove(source));
        save(replacement);
        return true;
    }

    private void save(Map<String, Position> replacement) throws IOException {
        Properties data = new Properties();
        replacement.forEach((key, position) -> data.setProperty(key, position.encode()));
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), ".locations-", ".tmp");
        try {
            try (var output = Files.newBufferedWriter(temp)) {
                data.store(output, "Moonbase runtime data");
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            positions = Map.copyOf(replacement);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
