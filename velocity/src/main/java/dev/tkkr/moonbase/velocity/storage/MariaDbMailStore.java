package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.utility.MailStore;
import dev.tkkr.moonbase.utility.UtilitySettings;
import dev.tkkr.moonbase.velocity.config.AppConfig;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Mail shared by every proxy that uses the same MariaDB database. Sending locks the recipient's mailbox rows, so two
 * proxies delivering to the same player at once cannot both pass its limits.
 */
public final class MariaDbMailStore implements MailStore {
    @FunctionalInterface
    private interface SqlSupplier<T> {
        T get() throws SQLException;
    }

    private final DataSource dataSource;
    private final Clock clock;
    private final String table;
    private final ThreadPoolExecutor executor;

    public MariaDbMailStore(DataSource dataSource, AppConfig.MariaDb config, Clock clock) throws SQLException {
        this.dataSource = dataSource;
        this.clock = clock;
        table = MariaDbSocialRepository.table(config.tablePrefix + "_mail");
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        letter_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        recipient_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        sender_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        sender_name VARCHAR(64) NOT NULL,
                        sent_at BIGINT NOT NULL,
                        body TEXT NOT NULL,
                        is_read BOOLEAN NOT NULL DEFAULT FALSE,
                        PRIMARY KEY (letter_id),
                        KEY idx_mail_recipient (recipient_id, sent_at)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """.formatted(table));
        }
        executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(config.maxQueuedOperations),
                Thread.ofPlatform().name("moonbase-mail-", 0).factory(), new ThreadPoolExecutor.AbortPolicy());
    }

    @Override
    public CompletionStage<Delivery> send(Letter letter, UtilitySettings.Mail limits) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                connection.setAutoCommit(false);
                try {
                    expire(connection, letter.recipient(), limits);
                    int total = 0;
                    int fromSender = 0;
                    try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT sender_id FROM " + table + " WHERE recipient_id = ? FOR UPDATE")) {
                        statement.setString(1, letter.recipient().toString());
                        try (ResultSet result = statement.executeQuery()) {
                            while (result.next()) {
                                total++;
                                if (letter.sender().toString().equals(result.getString(1))) {
                                    fromSender++;
                                }
                            }
                        }
                    }
                    Delivery delivery = total >= limits.maxMessages() ? Delivery.MAILBOX_FULL
                            : fromSender >= limits.maxPerSender() ? Delivery.SENDER_LIMIT : Delivery.SENT;
                    if (delivery == Delivery.SENT) {
                        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO " + table
                                + " (letter_id, recipient_id, sender_id, sender_name, sent_at, body, is_read)"
                                + " VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                            statement.setString(1, letter.id().toString());
                            statement.setString(2, letter.recipient().toString());
                            statement.setString(3, letter.sender().toString());
                            statement.setString(4, letter.senderName());
                            statement.setLong(5, letter.sent().toEpochMilli());
                            statement.setString(6, letter.text());
                            statement.setBoolean(7, letter.read());
                            statement.executeUpdate();
                        }
                    }
                    connection.commit();
                    return delivery;
                } catch (SQLException | RuntimeException failure) {
                    rollback(connection, failure);
                    throw failure;
                }
            }
        });
    }

    @Override
    public CompletionStage<List<Letter>> mailbox(UUID recipient, UtilitySettings.Mail limits) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                expire(connection, recipient, limits);
                List<Letter> letters = new ArrayList<>();
                try (PreparedStatement statement = connection.prepareStatement("SELECT letter_id, sender_id, "
                        + "sender_name, sent_at, body, is_read FROM " + table
                        + " WHERE recipient_id = ? ORDER BY sent_at, letter_id")) {
                    statement.setString(1, recipient.toString());
                    try (ResultSet result = statement.executeQuery()) {
                        while (result.next()) {
                            letters.add(new Letter(UUID.fromString(result.getString(1)), recipient,
                                    UUID.fromString(result.getString(2)), result.getString(3),
                                    Instant.ofEpochMilli(result.getLong(4)), result.getString(5), result.getBoolean(6)));
                        }
                    }
                }
                return List.copyOf(letters);
            }
        });
    }

    @Override
    public CompletionStage<Void> markRead(UUID recipient, Collection<UUID> letters) {
        return update("UPDATE " + table + " SET is_read = TRUE WHERE recipient_id = ? AND letter_id IN ",
                recipient, letters).thenApply(ignored -> null);
    }

    @Override
    public CompletionStage<Integer> delete(UUID recipient, Collection<UUID> letters) {
        return update("DELETE FROM " + table + " WHERE recipient_id = ? AND letter_id IN ", recipient, letters);
    }

    @Override
    public CompletionStage<Integer> unread(UUID recipient, UtilitySettings.Mail limits) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                expire(connection, recipient, limits);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT COUNT(*) FROM " + table + " WHERE recipient_id = ? AND is_read = FALSE")) {
                    statement.setString(1, recipient.toString());
                    try (ResultSet result = statement.executeQuery()) {
                        return result.next() ? result.getInt(1) : 0;
                    }
                }
            }
        });
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /** Runs {@code prefix} followed by an ID list for the recipient's {@code letters}, returning the rows changed. */
    private CompletionStage<Integer> update(String prefix, UUID recipient, Collection<UUID> letters) {
        if (letters.isEmpty()) {
            return CompletableFuture.completedFuture(0);
        }
        List<UUID> ids = List.copyOf(letters);
        return supply(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         prefix + "(" + String.join(", ", Collections.nCopies(ids.size(), "?")) + ")")) {
                statement.setString(1, recipient.toString());
                for (int index = 0; index < ids.size(); index++) {
                    statement.setString(index + 2, ids.get(index).toString());
                }
                return statement.executeUpdate();
            }
        });
    }

    private void expire(Connection connection, UUID recipient, UtilitySettings.Mail limits) throws SQLException {
        Instant cutoff = MailStore.cutoff(clock.instant(), limits);
        if (cutoff == null) {
            return;
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM " + table + " WHERE recipient_id = ? AND sent_at < ?")) {
            statement.setString(1, recipient.toString());
            statement.setLong(2, cutoff.toEpochMilli());
            statement.executeUpdate();
        }
    }

    private static void rollback(Connection connection, Exception failure) {
        try {
            connection.rollback();
        } catch (SQLException rollback) {
            failure.addSuppressed(rollback);
        }
    }

    private <T> CompletionStage<T> supply(SqlSupplier<T> supplier) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return supplier.get();
                } catch (SQLException failure) {
                    throw new CompletionException(failure);
                }
            }, executor);
        } catch (RejectedExecutionException failure) {
            return CompletableFuture.failedFuture(new IllegalStateException("MariaDB mail queue is full", failure));
        }
    }
}
