package dev.tkkr.moonbase.velocity.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class StorageFiles {
    private StorageFiles() {
    }

    /** Renames a file whose records were imported so they are not imported again, keeping it as a backup. */
    static Path retire(Path file) throws IOException {
        Path target = file.resolveSibling(file.getFileName() + ".imported");
        if (Files.exists(target)) {
            target = file.resolveSibling(file.getFileName() + ".imported-" + System.currentTimeMillis());
        }
        return Files.move(file, target);
    }
}
