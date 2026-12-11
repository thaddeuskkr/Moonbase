package dev.tkkr.moonbase.utility;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * Mail kept in a properties file, written atomically after every change. Operations run on {@code executor}: a
 * standalone backend runs them in place on the game thread, and Velocity uses a worker thread.
 */
public final class FileMailStore implements MailStore {
    private final Path file;
    private final Clock clock;
    private final Executor executor;
    private final Map<UUID, List<Letter>> mailboxes = new HashMap<>();

    public FileMailStore(Path file, Clock clock, Executor executor) throws IOException {
        this.file = file;
        this.clock = clock;
        this.executor = executor;
        if (Files.notExists(file)) {
            return;
        }
        Properties data = new Properties();
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            data.load(reader);
        }
        Map<UUID, Map<String, String>> fields = new HashMap<>();
        try {
            for (String key : data.stringPropertyNames()) {
                int separator = key.indexOf('.');
                fields.computeIfAbsent(UUID.fromString(key.substring(0, separator)), ignored -> new HashMap<>())
                        .put(key.substring(separator + 1), data.getProperty(key));
            }
            fields.forEach((id, values) -> {
                Letter letter = new Letter(id, UUID.fromString(values.get("recipient")),
                        UUID.fromString(values.get("sender")), values.get("sender-name"),
                        Instant.ofEpochMilli(Long.parseLong(values.get("sent"))), values.get("text"),
                        Boolean.parseBoolean(values.get("read")));
                mailboxes.computeIfAbsent(letter.recipient(), ignored -> new ArrayList<>()).add(letter);
            });
        } catch (RuntimeException malformed) {
            throw new IOException("Unable to read mail at " + file, malformed);
        }
        mailboxes.values().forEach(letters -> letters.sort(Comparator.comparing(Letter::sent)));
    }

    @Override
    public CompletionStage<Delivery> send(Letter letter, UtilitySettings.Mail limits) {
        return run(() -> {
            List<Letter> letters = current(letter.recipient(), limits);
            if (letters.size() >= limits.maxMessages()) {
                return Delivery.MAILBOX_FULL;
            }
            if (letters.stream().filter(stored -> stored.sender().equals(letter.sender())).count()
                    >= limits.maxPerSender()) {
                return Delivery.SENDER_LIMIT;
            }
            mailboxes.computeIfAbsent(letter.recipient(), ignored -> new ArrayList<>()).add(letter);
            save();
            return Delivery.SENT;
        });
    }

    @Override
    public CompletionStage<List<Letter>> mailbox(UUID recipient, UtilitySettings.Mail limits) {
        return run(() -> List.copyOf(current(recipient, limits)));
    }

    @Override
    public CompletionStage<Void> markRead(UUID recipient, Collection<UUID> letters) {
        Set<UUID> ids = new HashSet<>(letters);
        return run(() -> {
            List<Letter> stored = mailboxes.getOrDefault(recipient, List.of());
            boolean changed = false;
            for (int index = 0; index < stored.size(); index++) {
                Letter letter = stored.get(index);
                if (!letter.read() && ids.contains(letter.id())) {
                    stored.set(index, new Letter(letter.id(), letter.recipient(), letter.sender(), letter.senderName(),
                            letter.sent(), letter.text(), true));
                    changed = true;
                }
            }
            if (changed) {
                save();
            }
            return null;
        });
    }

    @Override
    public CompletionStage<Integer> delete(UUID recipient, Collection<UUID> letters) {
        Set<UUID> ids = new HashSet<>(letters);
        return run(() -> {
            List<Letter> stored = mailboxes.get(recipient);
            if (stored == null) {
                return 0;
            }
            int before = stored.size();
            stored.removeIf(letter -> ids.contains(letter.id()));
            int removed = before - stored.size();
            if (stored.isEmpty()) {
                mailboxes.remove(recipient);
            }
            if (removed > 0) {
                save();
            }
            return removed;
        });
    }

    @Override
    public CompletionStage<Integer> unread(UUID recipient, UtilitySettings.Mail limits) {
        return run(() -> (int) current(recipient, limits).stream().filter(letter -> !letter.read()).count());
    }

    /** Every change is already on disk. Shuts down {@code executor} when it is an executor service. */
    @Override
    public void close() {
        if (executor instanceof java.util.concurrent.ExecutorService service) {
            service.shutdown();
            try {
                if (!service.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    service.shutdownNow();
                }
            } catch (InterruptedException interrupted) {
                service.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Returns the recipient's mailbox after dropping expired letters, saving when any were dropped. */
    private List<Letter> current(UUID recipient, UtilitySettings.Mail limits) throws IOException {
        List<Letter> letters = mailboxes.get(recipient);
        if (letters == null) {
            return List.of();
        }
        Instant cutoff = MailStore.cutoff(clock.instant(), limits);
        if (cutoff != null && letters.removeIf(letter -> letter.sent().isBefore(cutoff))) {
            if (letters.isEmpty()) {
                mailboxes.remove(recipient);
            }
            save();
        }
        return letters;
    }

    private void save() throws IOException {
        Properties data = new Properties();
        mailboxes.values().forEach(letters -> letters.forEach(letter -> {
            String key = letter.id() + ".";
            data.setProperty(key + "recipient", letter.recipient().toString());
            data.setProperty(key + "sender", letter.sender().toString());
            data.setProperty(key + "sender-name", letter.senderName());
            data.setProperty(key + "sent", Long.toString(letter.sent().toEpochMilli()));
            data.setProperty(key + "text", letter.text());
            data.setProperty(key + "read", Boolean.toString(letter.read()));
        }));
        StringWriter contents = new StringWriter();
        data.store(contents, "Moonbase offline mail");
        Path directory = file.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, ".moonbase-mail-", ".tmp");
        try {
            Files.writeString(temporary, contents.toString(), StandardCharsets.UTF_8);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    @FunctionalInterface
    private interface Operation<T> {
        T run() throws IOException;
    }

    private <T> CompletionStage<T> run(Operation<T> operation) {
        Supplier<T> locked = () -> {
            synchronized (this) {
                try {
                    return operation.run();
                } catch (IOException failure) {
                    throw new CompletionException(failure);
                }
            }
        };
        try {
            return CompletableFuture.supplyAsync(locked, executor);
        } catch (java.util.concurrent.RejectedExecutionException closed) {
            return CompletableFuture.failedFuture(closed);
        }
    }
}
