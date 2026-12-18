package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.service.AtomicFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Mail kept in a properties file, written atomically after every change. Operations run on {@code executor}: a
 * standalone backend runs them in place on the game thread, and Velocity uses a worker thread.
 */
public final class FileMailStore implements MailStore {
    // Use the same precision and tie-break as MariaDB, including after a restart.
    private static final Comparator<Letter> ORDER = Comparator.comparingLong((Letter letter) -> letter.sent().toEpochMilli())
            .thenComparing(letter -> letter.id().toString());
    private final Path file;
    private final Clock clock;
    private final Executor executor;
    private Map<UUID, List<Letter>> mailboxes = new HashMap<>();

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
        mailboxes.values().forEach(letters -> letters.sort(ORDER));
    }

    @Override
    public CompletionStage<Delivery> send(Letter letter, UtilitySettings.Mail limits) {
        return update(letter.recipient(), limits, letters -> {
            if (letters.size() >= limits.maxMessages()) {
                return Delivery.MAILBOX_FULL;
            }
            if (letters.stream().filter(stored -> stored.sender().equals(letter.sender())).count()
                    >= limits.maxPerSender()) {
                return Delivery.SENDER_LIMIT;
            }
            letters.add(letter);
            letters.sort(ORDER);
            return Delivery.SENT;
        });
    }

    @Override
    public CompletionStage<List<Letter>> mailbox(UUID recipient, UtilitySettings.Mail limits) {
        return update(recipient, limits, List::copyOf);
    }

    @Override
    public CompletionStage<Void> markRead(UUID recipient, Collection<UUID> letters) {
        Set<UUID> ids = new HashSet<>(letters);
        return update(recipient, null, stored -> {
            stored.replaceAll(letter -> letter.read() || !ids.contains(letter.id()) ? letter
                    : new Letter(letter.id(), recipient, letter.sender(), letter.senderName(),
                            letter.sent(), letter.text(), true));
            return null;
        });
    }

    @Override
    public CompletionStage<Integer> delete(UUID recipient, Collection<UUID> letters) {
        Set<UUID> ids = new HashSet<>(letters);
        return update(recipient, null, stored -> {
            int before = stored.size();
            stored.removeIf(letter -> ids.contains(letter.id()));
            return before - stored.size();
        });
    }

    @Override
    public CompletionStage<Integer> unread(UUID recipient, UtilitySettings.Mail limits) {
        return update(recipient, limits, letters -> (int) letters.stream().filter(letter -> !letter.read()).count());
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

    /** Stage expiry and the requested change together so a failed write leaves the live mailbox intact. */
    private <T> CompletionStage<T> update(UUID recipient, UtilitySettings.Mail limits, Function<List<Letter>, T> operation) {
        Supplier<T> locked = () -> {
            synchronized (this) {
                var original = mailboxes.getOrDefault(recipient, List.of());
                var letters = new ArrayList<>(original);
                Instant cutoff = limits == null ? null : MailStore.cutoff(clock.instant(), limits);
                if (cutoff != null) letters.removeIf(letter -> letter.sent().isBefore(cutoff));
                T result = operation.apply(letters);
                if (!letters.equals(original)) {
                    try {
                        save(recipient, letters);
                    } catch (IOException failure) {
                        throw new CompletionException(failure);
                    }
                }
                return result;
            }
        };
        try {
            return CompletableFuture.supplyAsync(locked, executor);
        } catch (java.util.concurrent.RejectedExecutionException closed) {
            return CompletableFuture.failedFuture(closed);
        }
    }

    private void save(UUID recipient, List<Letter> letters) throws IOException {
        var updated = new HashMap<>(mailboxes);
        if (letters.isEmpty()) updated.remove(recipient);
        else updated.put(recipient, letters);
        Properties data = new Properties();
        updated.values().forEach(mailbox -> mailbox.forEach(letter -> {
            String key = letter.id() + ".";
            data.setProperty(key + "recipient", letter.recipient().toString());
            data.setProperty(key + "sender", letter.sender().toString());
            data.setProperty(key + "sender-name", letter.senderName());
            data.setProperty(key + "sent", Long.toString(letter.sent().toEpochMilli()));
            data.setProperty(key + "text", letter.text());
            data.setProperty(key + "read", Boolean.toString(letter.read()));
        }));
        AtomicFiles.store(file, data, "Moonbase offline mail");
        mailboxes = updated;
    }
}
