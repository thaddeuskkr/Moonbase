package dev.tkkr.moonbase.velocity.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import dev.tkkr.moonbase.core.service.InMemorySocialRepository;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class FileSocialRepository extends InMemorySocialRepository {
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final Path file;
    private final Logger logger;
    private final ScheduledExecutorService writer;
    private long savedRevision;

    public FileSocialRepository(Path file, String defaultChannel, Logger logger) throws IOException {
        super(defaultChannel);
        this.file = file;
        this.logger = logger;
        if (Files.exists(file)) {
            Snapshot state = mapper.readValue(file.toFile(), Snapshot.class);
            restore(state);
            savedRevision = state.revision();
        }
        writer = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("moonbase-social-storage").factory());
        writer.scheduleWithFixedDelay(this::save, 2, 2, TimeUnit.SECONDS);
    }

    private void save() {
        try {
            Snapshot state = snapshotAfter(savedRevision);
            if (state == null) {
                return;
            }
            Path temp = Files.createTempFile(file.getParent(), ".moonbase-social-", ".tmp");
            try {
                mapper.writeValue(temp.toFile(), state);
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                savedRevision = state.revision();
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException error) {
            logger.error("Could not save Moonbase social state", error);
        }
    }

    @Override
    public void close() {
        writer.shutdown();
        try {
            if (writer.awaitTermination(5, TimeUnit.SECONDS)) {
                save();
            } else {
                logger.error("Moonbase social storage did not finish before shutdown");
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }
}
