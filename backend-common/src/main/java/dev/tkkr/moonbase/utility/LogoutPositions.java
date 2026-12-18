package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.utility.UtilityCommands.Position;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

final class LogoutPositions {
    private final Path directory;

    LogoutPositions(Path directory) {
        this.directory = directory;
    }

    Position read(UUID id) throws IOException {
        Path stored = directory.resolve(id.toString());
        if (!Files.exists(stored)) return null;
        var lines = Files.readAllLines(stored);
        return lines.isEmpty() ? null : decode(lines.getFirst());
    }

    /** Only accept unmarked legacy positions for an ordinary, non-hidden logout. */
    Position publicPosition(UUID id, boolean allowLegacy) throws IOException {
        Path stored = directory.resolve(id.toString());
        if (!Files.exists(stored)) return null;
        var lines = Files.readAllLines(stored);
        if (lines.isEmpty()) return null;
        if (lines.size() == 1) return allowLegacy ? decode(lines.getFirst()) : null;
        return switch (lines.get(1)) {
            case "public" -> decode(lines.getFirst());
            case "private" -> null;
            default -> decode(lines.get(1));
        };
    }

    private static Position decode(String value) throws IOException {
        try {
            return Position.decode(value);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid stored logout position", invalid);
        }
    }

    void write(UUID id, Position position, boolean concealed) throws IOException {
        Position visible = concealed ? publicPosition(id, false) : null;
        String snapshot = !concealed ? "public" : visible == null ? "private" : visible.encode();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, ".logout-", ".tmp");
        try {
            Files.writeString(temporary, position.encode() + "\n" + snapshot);
            Files.move(temporary, directory.resolve(id.toString()),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
