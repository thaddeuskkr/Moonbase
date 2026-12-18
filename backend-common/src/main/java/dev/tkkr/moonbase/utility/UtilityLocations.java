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
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;

public final class UtilityLocations {
    record Share(UUID owner, String home, UUID guest, String ownerName, String guestName) {
        String key() {
            return "home/" + owner + "/" + home;
        }
    }

    private Set<Share> shares = Set.of();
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
        Set<Share> grants = new HashSet<>();
        Map<String, Position> loaded = new LinkedHashMap<>();
        try {
            for (String key : data.stringPropertyNames()) {
                if (key.startsWith("share/")) {
                    String[] fields = key.split("/", -1);
                    String[] names = data.getProperty(key).split("/", -1);
                    if (fields.length != 4 || names.length != 2) {
                        throw new IllegalArgumentException("Malformed home share");
                    }
                    grants.add(new Share(UUID.fromString(fields[1]), fields[2], UUID.fromString(fields[3]), names[0], names[1]));
                } else {
                    loaded.put(key, Position.decode(data.getProperty(key)));
                }
            }
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid destination coordinates in " + file, malformed);
        }
        positions = Map.copyOf(loaded);
        grants.removeIf(share -> !positions.containsKey(share.key()));
        shares = Set.copyOf(grants);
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
        save(replacement, shares);
    }

    List<Share> shares(UUID player, boolean incoming) {
        return shares.stream().filter(s -> (incoming ? s.guest() : s.owner()).equals(player))
                .sorted(java.util.Comparator.comparing(Share::home).thenComparing(Share::owner).thenComparing(Share::guest))
                .toList();
    }

    boolean shared(Share share) {
        return shares.contains(share);
    }

    void share(Share share, boolean grant) throws IOException {
        if (!positions.containsKey(share.key())) {
            throw new IllegalArgumentException("No such home");
        }
        Set<Share> updated = new HashSet<>(shares);
        updated.removeIf(s -> s.key().equals(share.key()) && s.guest().equals(share.guest()));
        if (grant) {
            updated.add(share);
        }
        save(positions, updated);
    }

    boolean remove(String key) throws IOException {
        if (!positions.containsKey(key)) {
            return false;
        }
        Map<String, Position> replacement = new LinkedHashMap<>(positions);
        replacement.remove(key);
        Set<Share> updated = new HashSet<>(shares);
        updated.removeIf(share -> share.key().equals(key));
        save(replacement, updated);
        return true;
    }

    boolean rename(String source, String destination) throws IOException {
        if (!positions.containsKey(source) || positions.containsKey(destination)) {
            return false;
        }
        Map<String, Position> replacement = new LinkedHashMap<>(positions);
        replacement.put(destination, replacement.remove(source));
        Set<Share> updated = new HashSet<>();
        for (Share share : shares) {
            updated.add(share.key().equals(source)
                    ? new Share(share.owner(), destination.substring(destination.lastIndexOf('/') + 1), share.guest(),
                            share.ownerName(), share.guestName()) : share);
        }
        save(replacement, updated);
        return true;
    }

    private void save(Map<String, Position> replacement, Set<Share> updated) throws IOException {
        Properties data = new Properties();
        replacement.forEach((key, position) -> data.setProperty(key, position.encode()));
        updated.forEach(s -> data.setProperty("share/" + s.owner() + "/" + s.home() + "/" + s.guest(),
                s.ownerName() + "/" + s.guestName()));
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), ".locations-", ".tmp");
        try {
            try (var output = Files.newBufferedWriter(temp)) {
                data.store(output, "Moonbase runtime data");
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            positions = Map.copyOf(replacement);
            shares = Set.copyOf(updated);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
