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
        return Files.exists(stored) ? Position.decode(Files.readString(stored)) : null;
    }

    void write(UUID id, Position position) throws IOException {
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, ".logout-", ".tmp");
        try {
            Files.writeString(temporary, position.encode());
            Files.move(temporary, directory.resolve(id.toString()),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
