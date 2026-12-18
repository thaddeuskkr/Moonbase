package dev.tkkr.moonbase.core.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/** Stage runtime data beside its destination. Publish in-memory changes only after replacement succeeds. */
public final class AtomicFiles {
    private AtomicFiles() {}

    @FunctionalInterface
    public interface Writer {
        void write(Path temporary) throws IOException;
    }

    public static void replace(Path file, Writer writer) throws IOException {
        Path directory = file.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, ".moonbase-", ".tmp");
        try {
            writer.write(temporary);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public static void store(Path file, Properties data, String comment) throws IOException {
        replace(file, temporary -> {
            try (var writer = Files.newBufferedWriter(temporary)) {
                data.store(writer, comment);
            }
        });
    }
}
