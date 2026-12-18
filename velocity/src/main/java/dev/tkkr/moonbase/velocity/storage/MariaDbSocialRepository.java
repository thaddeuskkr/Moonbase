package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.RequestAudience;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupChange;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupFailure;
import dev.tkkr.moonbase.core.model.GroupInvitation;
import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.model.GroupRole;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.model.PlayerSettings;
import dev.tkkr.moonbase.core.model.PlayerSocialState;
import dev.tkkr.moonbase.core.service.GroupChannels;
import dev.tkkr.moonbase.core.service.GroupNames;
import dev.tkkr.moonbase.core.service.GroupPasswords;
import dev.tkkr.moonbase.core.service.GroupUpdate;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.velocity.config.AppConfig;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** MariaDB-backed social state with transactional group mutations and database constraints. */
public final class MariaDbSocialRepository implements SocialRepository {
    private record StoredGroup(Group group, String passwordHash) {
    }

    @FunctionalInterface
    private interface SqlSupplier<T> {
        T get() throws SQLException;
    }

    @FunctionalInterface
    private interface SqlRunnable {
        void run() throws SQLException;
    }

    private final GroupPasswords.Attempts passwords = new GroupPasswords.Attempts();
    private final HikariDataSource dataSource;
    private final ExecutorService executor;
    private final String playersTable;
    private final String settingsTable;
    private final String groupsTable;
    private final String membersTable;
    private final String preferencesTable;
    private final String bansTable;
    private final String invitesTable;
    private final String ignoresTable;
    private volatile String defaultChannel;

    public MariaDbSocialRepository(AppConfig.MariaDb config, String defaultChannel) throws SQLException {
        this.defaultChannel = defaultChannel;
        String prefix = config.tablePrefix;
        playersTable = table(prefix + "_players");
        settingsTable = table(prefix + "_player_settings");
        groupsTable = table(prefix + "_groups");
        membersTable = table(prefix + "_group_members");
        preferencesTable = table(prefix + "_preferences");
        bansTable = table(prefix + "_group_bans");
        invitesTable = table(prefix + "_group_invites");
        ignoresTable = table(prefix + "_ignores");
        executor = new ThreadPoolExecutor(
                config.workerThreads,
                config.workerThreads,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(config.maxQueuedOperations),
                Thread.ofPlatform().name("moonbase-mariadb-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());

        HikariConfig pool = new HikariConfig();
        pool.setPoolName("Moonbase-MariaDB");
        pool.setDriverClassName(org.mariadb.jdbc.Driver.class.getName());
        pool.setJdbcUrl(config.jdbcUrl);
        pool.setUsername(config.username);
        pool.setPassword(config.password);
        pool.setMaximumPoolSize(config.maximumPoolSize);
        pool.setMinimumIdle(config.minimumIdle);
        pool.setConnectionTimeout(config.connectionTimeoutMillis);
        pool.setValidationTimeout(config.validationTimeoutMillis);
        pool.setIdleTimeout(config.idleTimeoutMillis);
        pool.setMaxLifetime(config.maxLifetimeMillis);
        pool.setInitializationFailTimeout(config.connectionTimeoutMillis);
        pool.setTransactionIsolation("TRANSACTION_REPEATABLE_READ");
        pool.addDataSourceProperty("connectTimeout", Long.toString(config.connectTimeoutMillis));
        pool.addDataSourceProperty("socketTimeout", Long.toString(config.socketTimeoutMillis));

        HikariDataSource created = null;
        try {
            created = new HikariDataSource(pool);
            dataSource = created;
            initializeSchema();
        } catch (RuntimeException | SQLException error) {
            if (created != null) {
                created.close();
            }
            executor.shutdownNow();
            throw error;
        }
    }

    public CompletionStage<Boolean> probe() {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                return connection.isValid(2);
            }
        });
    }

    @Override
    public void setDefaultChannel(String defaultChannel) {
        this.defaultChannel = defaultChannel;
    }

    private void initializeSchema() throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        player_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        username VARCHAR(64) NOT NULL,
                        updated_at BIGINT NOT NULL,
                        PRIMARY KEY (player_id)
                    ) ENGINE=InnoDB
                    """.formatted(playersTable));
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        player_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        preference VARCHAR(64) NOT NULL,
                        enabled BOOLEAN NOT NULL,
                        PRIMARY KEY (player_id, preference)
                    ) ENGINE=InnoDB
                    """.formatted(preferencesTable));
            // Old one-way contacts must never grant access or disclose a player's presence.
            statement.executeUpdate("""
                    UPDATE %1$s a LEFT JOIN %1$s b
                      ON b.player_id = SUBSTRING(a.preference, 8)
                     AND b.preference = CONCAT('friend-', a.player_id) AND b.enabled
                    SET a.preference = CONCAT('prior-', SUBSTRING(a.preference, 8))
                    WHERE a.preference LIKE 'friend-%%' AND a.enabled AND b.player_id IS NULL
                    """.formatted(preferencesTable));
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        player_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        active_channel VARCHAR(96) NOT NULL,
                        direct_messages_enabled BOOLEAN NOT NULL DEFAULT TRUE,
                        group_invites_enabled BOOLEAN NOT NULL DEFAULT TRUE,
                        PRIMARY KEY (player_id)
                    ) ENGINE=InnoDB
                    """.formatted(settingsTable));
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        group_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        name VARCHAR(32) NOT NULL,
                        normalized_name VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        owner_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        visibility VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        password_hash VARCHAR(255) NULL,
                        tag VARCHAR(6) NOT NULL DEFAULT '',
                        colour VARCHAR(16) NOT NULL DEFAULT '',
                        created_at BIGINT NOT NULL,
                        PRIMARY KEY (group_id),
                        UNIQUE KEY uq_normalized_name (normalized_name)
                    ) ENGINE=InnoDB
                    """.formatted(groupsTable));
            try (ResultSet columns = statement.executeQuery("SHOW COLUMNS FROM " + groupsTable
                    + " WHERE Field IN ('tag','colour')")) {
                if (!columns.next() || !columns.next()) {
                    statement.executeUpdate("ALTER TABLE " + groupsTable
                            + " ADD COLUMN IF NOT EXISTS tag VARCHAR(6) NOT NULL DEFAULT '',"
                            + " ADD COLUMN IF NOT EXISTS colour VARCHAR(16) NOT NULL DEFAULT ''");
                }
            }
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        player_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        group_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        role VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        joined_at BIGINT NOT NULL,
                        inactive BOOLEAN NOT NULL DEFAULT FALSE,
                        PRIMARY KEY (player_id, group_id),
                        KEY idx_group_members_group (group_id),
                        FOREIGN KEY (group_id) REFERENCES %s (group_id) ON DELETE CASCADE
                    ) ENGINE=InnoDB
                    """.formatted(membersTable, groupsTable));
            // Existing rows are the player's only membership, so each starts selected.
            boolean legacy;
            try (ResultSet columns = statement.executeQuery("SHOW INDEX FROM " + membersTable
                    + " WHERE Key_name = 'PRIMARY' AND Column_name = 'group_id'")) {
                legacy = !columns.next();
            }
            if (legacy) {
                statement.executeUpdate("ALTER TABLE " + membersTable
                        + " DROP PRIMARY KEY, ADD PRIMARY KEY (player_id, group_id),"
                        + " ADD COLUMN IF NOT EXISTS inactive BOOLEAN NOT NULL DEFAULT FALSE");
            }
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        invited_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        group_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        inviter_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        expires_at BIGINT NOT NULL,
                        PRIMARY KEY (invited_id, group_id),
                        KEY idx_group_invites_group (group_id),
                        KEY idx_group_invites_expiry (expires_at),
                        FOREIGN KEY (group_id) REFERENCES %s (group_id) ON DELETE CASCADE
                    ) ENGINE=InnoDB
                    """.formatted(invitesTable, groupsTable));
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        group_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        player_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        PRIMARY KEY (group_id, player_id),
                        FOREIGN KEY (group_id) REFERENCES %s (group_id) ON DELETE CASCADE
                    ) ENGINE=InnoDB
                    """.formatted(bansTable, groupsTable));
            boolean needsInvitePreference;
            try (ResultSet columns = statement.executeQuery("SHOW COLUMNS FROM " + settingsTable
                    + " WHERE Field = 'group_invites_enabled'")) {
                needsInvitePreference = !columns.next();
            }
            if (needsInvitePreference) {
                statement.executeUpdate("ALTER TABLE " + settingsTable
                        + " ADD COLUMN IF NOT EXISTS group_invites_enabled BOOLEAN NOT NULL DEFAULT TRUE");
            }
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS %s (
                        owner_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        ignored_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
                        created_at BIGINT NOT NULL,
                        PRIMARY KEY (owner_id, ignored_id),
                        KEY idx_ignores_ignored (ignored_id)
                    ) ENGINE=InnoDB
                    """.formatted(ignoresTable));
            try (PreparedStatement cleanup = connection.prepareStatement(
                    "DELETE FROM " + invitesTable + " WHERE expires_at <= ?")) {
                cleanup.setLong(1, System.currentTimeMillis());
                cleanup.executeUpdate();
            }
        }
    }

    @Override
    public CompletionStage<PlayerSettings> settings(UUID playerId, String requestedDefaultChannel) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                ensureSettings(connection, playerId, requestedDefaultChannel);
                return requireSettings(connection, playerId);
            }
        });
    }

    @Override
    public CompletionStage<PlayerSocialState> loadPlayerState(
            UUID playerId,
            String requestedDefaultChannel
    ) {
        return loadPlayerStateSnapshot(playerId, null, requestedDefaultChannel);
    }

    @Override
    public CompletionStage<PlayerSocialState> loadPlayerState(
            UUID playerId,
            String username,
            String requestedDefaultChannel
    ) {
        return loadPlayerStateSnapshot(playerId, username, requestedDefaultChannel);
    }

    private CompletionStage<PlayerSocialState> loadPlayerStateSnapshot(
            UUID playerId,
            String username,
            String requestedDefaultChannel
    ) {
        return supply(() -> transaction(connection -> {
            if (username != null) {
                upsertPlayerName(connection, playerId, username);
            }
            ensureSettings(connection, playerId, requestedDefaultChannel);
            PlayerSettings settings = requireSettings(connection, playerId);
            List<GroupMembership> all = findMemberships(connection, playerId, false);
            Optional<GroupMembership> membership = all.stream().filter(m -> !m.inactive()).findFirst();
            Set<UUID> members = membership.isEmpty()
                    ? Set.of()
                    : findGroupMembers(connection, membership.get().group().id());
            Set<UUID> ignored = findIgnoredPlayers(connection, playerId);
            return new PlayerSocialState(settings, all, ignored, members);
        }));
    }

    @Override
    public CompletionStage<Void> recordPlayerName(UUID playerId, String username) {
        return run(() -> {
            try (Connection connection = dataSource.getConnection()) {
                upsertPlayerName(connection, playerId, username);
            }
        });
    }

    @Override
    public CompletionStage<Map<UUID, String>> playerNames(Set<UUID> playerIds) {
        if (playerIds.isEmpty()) {
            return CompletableFuture.completedFuture(Map.of());
        }
        List<UUID> orderedIds = List.copyOf(playerIds);
        String placeholders = String.join(", ", java.util.Collections.nCopies(
                orderedIds.size(), "?"));
        return supply(() -> {
            Map<UUID, String> result = new LinkedHashMap<>();
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT player_id, username FROM " + playersTable
                                 + " WHERE player_id IN (" + placeholders + ")")) {
                for (int index = 0; index < orderedIds.size(); index++) {
                    statement.setString(index + 1, orderedIds.get(index).toString());
                }
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        result.put(UUID.fromString(rows.getString("player_id")),
                                rows.getString("username"));
                    }
                }
            }
            return Map.copyOf(result);
        });
    }

    @Override
    public CompletionStage<Void> setActiveChannel(UUID playerId, String channelId) {
        return run(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement("""
                         INSERT INTO %s (player_id, active_channel, direct_messages_enabled)
                         VALUES (?, ?, TRUE)
                         ON DUPLICATE KEY UPDATE active_channel = VALUE(active_channel)
                         """.formatted(settingsTable))) {
                statement.setString(1, playerId.toString());
                statement.setString(2, channelId);
                statement.executeUpdate();
            }
        });
    }

    @Override
    public CompletionStage<Void> selectGroup(UUID playerId, UUID groupId, boolean changeChannel) {
        return run(() -> transaction(connection -> {
            lockPlayer(connection, playerId);
            if (findMemberships(connection, playerId, true).stream().noneMatch(m -> m.group().id().equals(groupId))) {
                throw failure(GroupFailure.NOT_MEMBER, "You are not in that group.");
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE " + membersTable + " SET inactive = (group_id <> ?) WHERE player_id = ?")) {
                statement.setString(1, groupId.toString());
                statement.setString(2, playerId.toString());
                statement.executeUpdate();
            }
            if (changeChannel || GroupChannels.groupId(requireSettings(connection, playerId).activeChannel()).isPresent()) {
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE " + settingsTable + " SET active_channel = ? WHERE player_id = ?")) {
                    statement.setString(1, GroupChannels.id(groupId));
                    statement.setString(2, playerId.toString());
                    statement.executeUpdate();
                }
            }
            return null;
        }));
    }

    @Override
    public CompletionStage<Boolean> compareAndSetActiveChannel(
            UUID playerId,
            String expectedChannelId,
            String channelId
    ) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "UPDATE " + settingsTable
                                 + " SET active_channel = ? WHERE player_id = ? AND active_channel = ?")) {
                statement.setString(1, channelId);
                statement.setString(2, playerId.toString());
                statement.setString(3, expectedChannelId);
                return statement.executeUpdate() > 0;
            }
        });
    }

    @Override
    public CompletionStage<Void> setDirectMessagesEnabled(UUID playerId, boolean enabled) {
        return run(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement("""
                         INSERT INTO %s (player_id, active_channel, direct_messages_enabled)
                         VALUES (?, ?, ?)
                         ON DUPLICATE KEY UPDATE direct_messages_enabled = VALUE(direct_messages_enabled)
                         """.formatted(settingsTable))) {
                statement.setString(1, playerId.toString());
                statement.setString(2, defaultChannel);
                statement.setBoolean(3, enabled);
                statement.executeUpdate();
            }
        });
    }

    @Override
    public CompletionStage<Group> createGroup(
            UUID ownerId,
            String name,
            GroupVisibility visibility,
            String password
    ) {
        return supply(() -> {
            String normalizedName = GroupNames.normalize(name);
            String passwordHash = visibility.requiresPassword()
                    ? GroupPasswords.hash(password)
                    : null;
            UUID groupId = UUID.randomUUID();
            try {
                return transaction(connection -> {
                    lockPlayer(connection, ownerId);
                    try (PreparedStatement insertGroup = connection.prepareStatement("""
                            INSERT INTO %s
                                (group_id, name, normalized_name, owner_id, visibility, password_hash, created_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?)
                            """.formatted(groupsTable))) {
                        insertGroup.setString(1, groupId.toString());
                        insertGroup.setString(2, name);
                        insertGroup.setString(3, normalizedName);
                        insertGroup.setString(4, ownerId.toString());
                        insertGroup.setString(5, visibility.name());
                        insertGroup.setString(6, passwordHash);
                        insertGroup.setLong(7, System.currentTimeMillis());
                        insertGroup.executeUpdate();
                    }
                    insertMember(connection, ownerId, groupId, GroupRole.OWNER, findMemberships(connection, ownerId, true));
                    return new Group(groupId, name, normalizedName, ownerId, visibility,
                            passwordHash != null);
                });
            } catch (SQLException error) {
                if (isConstraintViolation(error)) {
                    if (groupNameExists(normalizedName)) {
                        throw failure(GroupFailure.NAME_TAKEN, "A group with that name already exists");
                    }
                }
                throw error;
            }
        });
    }

    @Override
    public CompletionStage<Optional<Group>> groupByName(String name) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                return Optional.ofNullable(findStoredGroup(connection, GroupNames.normalize(name), false))
                        .map(StoredGroup::group);
            }
        });
    }

    @Override
    public CompletionStage<List<Group>> listGroups(boolean includePrivate) {
        return supply(() -> {
            String sql = "SELECT group_id, name, normalized_name, owner_id, visibility, password_hash, tag, colour FROM "
                    + groupsTable
                    + (includePrivate ? "" : " WHERE visibility IN (?, ?)")
                    + " ORDER BY normalized_name";
            List<Group> result = new ArrayList<>();
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(sql)) {
                if (!includePrivate) {
                    statement.setString(1, GroupVisibility.PUBLIC.name());
                    statement.setString(2, GroupVisibility.LISTED_PASSWORD.name());
                }
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        result.add(readStoredGroup(rows).group());
                    }
                }
            }
            result.sort(Comparator.comparing(Group::normalizedName));
            return List.copyOf(result);
        });
    }

    @Override
    public CompletionStage<List<GroupMembership>> memberships(UUID playerId) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                return findMemberships(connection, playerId, false);
            }
        });
    }

    @Override
    public CompletionStage<Set<UUID>> sharedGroupPlayers(UUID player) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement query = connection.prepareStatement("SELECT DISTINCT peer.player_id FROM "
                         + membersTable + " mine JOIN " + membersTable + " peer ON peer.group_id = mine.group_id"
                         + " WHERE mine.player_id = ?")) {
                query.setString(1, player.toString());
                var peers = new HashSet<UUID>();
                try (ResultSet rows = query.executeQuery()) {
                    while (rows.next()) peers.add(UUID.fromString(rows.getString(1)));
                }
                return Set.copyOf(peers);
            }
        });
    }

    @Override
    public CompletionStage<Set<UUID>> groupMembers(UUID groupId) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                return findGroupMembers(connection, groupId);
            }
        });
    }

    @Override
    public CompletionStage<Optional<UUID>> knownPlayer(String username) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT player_id, username FROM " + playersTable + " WHERE username = ? LIMIT 2")) {
                statement.setString(1, username);
                try (ResultSet row = statement.executeQuery()) {
                    if (!row.next() || !username.equalsIgnoreCase(row.getString(2))) {
                        return Optional.empty();
                    }
                    UUID id = UUID.fromString(row.getString(1));
                    return row.next() ? Optional.empty() : Optional.of(id);
                }
            }
        });
    }

    @Override
    public CompletionStage<GroupChange> updateGroup(UUID actor, UUID groupId, GroupUpdate change) {
        return supply(() -> transaction(connection -> {
            StoredGroup stored;
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT * FROM " + groupsTable + " WHERE group_id = ? FOR UPDATE")) {
                statement.setString(1, groupId.toString());
                try (ResultSet row = statement.executeQuery()) {
                    if (!row.next()) {
                        throw failure(GroupFailure.NOT_FOUND, "That group does not exist.");
                    }
                    stored = readStoredGroup(row);
                }
            }
            Group group = change.apply(stored.group(), actor);
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE " + groupsTable + " SET visibility = ?, password_hash = ?, tag = ?, colour = ? WHERE group_id = ?")) {
                statement.setString(1, group.visibility().name());
                statement.setString(2, change.passwordHash(stored.passwordHash()));
                statement.setString(3, group.tag());
                statement.setString(4, group.colour());
                statement.setString(5, groupId.toString());
                statement.executeUpdate();
            }
            return new GroupChange(group, findGroupMembers(connection, groupId), false);
        }));
    }

    @Override
    public CompletionStage<List<GroupInvitation>> invitations(UUID player, Instant now) {
        return supply(() -> {
            List<GroupInvitation> result = new ArrayList<>();
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT g.*, i.inviter_id, i.expires_at FROM " + invitesTable + " i JOIN " + groupsTable
                                 + " g ON g.group_id = i.group_id WHERE invited_id = ? AND expires_at > ? ORDER BY expires_at")) {
                statement.setString(1, player.toString());
                statement.setLong(2, now.toEpochMilli());
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        result.add(new GroupInvitation(readStoredGroup(rows).group(),
                                UUID.fromString(rows.getString("inviter_id")), Instant.ofEpochMilli(rows.getLong("expires_at"))));
                    }
                }
            }
            return List.copyOf(result);
        });
    }

    @Override
    public CompletionStage<Void> declineInvite(UUID player, String groupName, Instant now) {
        return run(() -> transaction(connection -> {
            StoredGroup stored = findStoredGroup(connection, GroupNames.normalize(groupName), true);
            if (stored == null || !validInvite(connection, player, stored.group().id(), now.toEpochMilli(), true)) {
                throw failure(GroupFailure.INVITE_MISSING_OR_EXPIRED, "No pending invitation.");
            }
            deleteInvite(connection, player, stored.group().id());
            return null;
        }));
    }

    @Override
    public CompletionStage<Boolean> invitesEnabled(UUID player) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement query = connection.prepareStatement(
                         "SELECT group_invites_enabled FROM " + settingsTable + " WHERE player_id = ?")) {
                query.setString(1, player.toString());
                try (ResultSet rows = query.executeQuery()) {
                    return !rows.next() || rows.getBoolean(1);
                }
            }
        });
    }

    @Override
    public CompletionStage<Map<String, Boolean>> preferences(UUID player) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                return preferences(connection, player);
            }
        });
    }

    private Map<String, Boolean> preferences(Connection connection, UUID player) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT preference, enabled FROM " + preferencesTable + " WHERE player_id = ?")) {
            query.setString(1, player.toString());
            Map<String, Boolean> values = new LinkedHashMap<>();
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) values.put(rows.getString(1), rows.getBoolean(2));
            }
            return Map.copyOf(values);
        }
    }

    @Override
    public CompletionStage<Void> setPreferences(UUID player, Map<String, Boolean> changes) {
        if (changes.keySet().stream().anyMatch(Friendship::relationship)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Use a two-player friendship action"));
        }
        return run(() -> transaction(connection -> {
            lockPlayer(connection, player);
            writePreferences(connection, player, changes);
            return null;
        }));
    }

    private void writePreferences(Connection connection, UUID player, Map<String, Boolean> changes) throws SQLException {
        if (changes.isEmpty()) return;
        try (PreparedStatement update = connection.prepareStatement("INSERT INTO " + preferencesTable
                + " (player_id, preference, enabled) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE enabled = VALUES(enabled)");
             PreparedStatement remove = connection.prepareStatement("DELETE FROM " + preferencesTable
                     + " WHERE player_id = ? AND preference = ?")) {
            for (var entry : changes.entrySet()) {
                boolean forget = Friendship.relationship(entry.getKey()) && !entry.getValue();
                var statement = forget ? remove : update;
                statement.setString(1, player.toString());
                statement.setString(2, entry.getKey());
                if (!forget) statement.setBoolean(3, entry.getValue());
                statement.executeUpdate();
            }
        }
    }

    @Override
    public CompletionStage<Boolean> friends(UUID player, UUID other) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement query = connection.prepareStatement("SELECT enabled FROM " + preferencesTable
                         + " WHERE player_id = ? AND preference = ?")) {
                query.setString(1, player.toString());
                query.setString(2, RequestAudience.friend(other));
                try (ResultSet rows = query.executeQuery()) {
                    return rows.next() && rows.getBoolean(1);
                }
            }
        });
    }

    @Override
    public CompletionStage<Set<UUID>> friendRequestTargets(UUID actor, Set<UUID> candidates) {
        if (candidates.isEmpty()) return CompletableFuture.completedFuture(Set.of());
        // Read both ignore directions and the relevant preference rows in two queries, regardless of player count.
        var ids = new HashSet<>(candidates);
        ids.add(actor);
        String placeholders = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        return supply(() -> {
            var ignored = new HashSet<UUID>();
            Map<UUID, Map<String, Boolean>> prefs = new LinkedHashMap<>();
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement blocks = connection.prepareStatement("SELECT ignored_id FROM " + ignoresTable
                         + " WHERE owner_id = ? UNION ALL SELECT owner_id FROM " + ignoresTable + " WHERE ignored_id = ?");
                 PreparedStatement query = connection.prepareStatement("SELECT player_id, preference, enabled FROM "
                         + preferencesTable + " WHERE player_id IN (" + placeholders + ")"
                         + " AND (preference = ? OR preference LIKE 'friend-%' OR preference LIKE 'request-%')")) {
                blocks.setString(1, actor.toString());
                blocks.setString(2, actor.toString());
                try (ResultSet rows = blocks.executeQuery()) {
                    while (rows.next()) ignored.add(UUID.fromString(rows.getString(1)));
                }
                int index = 1;
                for (UUID id : ids) query.setString(index++, id.toString());
                query.setString(index, Friendship.REQUESTS);
                try (ResultSet rows = query.executeQuery()) {
                    while (rows.next()) {
                        prefs.computeIfAbsent(UUID.fromString(rows.getString(1)), unused -> new LinkedHashMap<>())
                                .put(rows.getString(2), rows.getBoolean(3));
                    }
                }
            }
            return Friendship.requestTargets(actor, candidates, prefs, ignored::contains);
        });
    }

    @Override
    public CompletionStage<Friendship.Result> friendship(UUID actor, UUID other, Friendship action) {
        return supply(() -> transaction(connection -> {
            // Lock in the same order for simultaneous or opposite requests.
            boolean first = actor.compareTo(other) < 0;
            lockPlayer(connection, first ? actor : other);
            lockPlayer(connection, first ? other : actor);
            boolean ignored;
            try (PreparedStatement query = connection.prepareStatement("SELECT 1 FROM " + ignoresTable
                    + " WHERE (owner_id = ? AND ignored_id = ?) OR (owner_id = ? AND ignored_id = ?) FOR UPDATE")) {
                query.setString(1, actor.toString());
                query.setString(2, other.toString());
                query.setString(3, other.toString());
                query.setString(4, actor.toString());
                try (ResultSet rows = query.executeQuery()) {
                    ignored = rows.next();
                }
            }
            var result = action.check(actor, other, preferences(connection, actor), preferences(connection, other), ignored);
            if (result == Friendship.Result.CHANGED) {
                writePreferences(connection, actor, action.changes(other, true));
                writePreferences(connection, other, action.changes(actor, false));
            }
            return result;
        }));
    }

    @Override
    public CompletionStage<Void> setInvitesEnabled(UUID player, boolean enabled) {
        return run(() -> transaction(connection -> {
            lockPlayer(connection, player);
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE " + settingsTable + " SET group_invites_enabled = ? WHERE player_id = ?")) {
                statement.setBoolean(1, enabled);
                statement.setString(2, player.toString());
                statement.executeUpdate();
            }
            return null;
        }));
    }

    private void checkBan(Connection connection, UUID group, UUID player) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM " + bansTable + " WHERE group_id = ? AND player_id = ? FOR UPDATE")) {
            statement.setString(1, group.toString());
            statement.setString(2, player.toString());
            try (ResultSet rows = statement.executeQuery()) {
                if (rows.next()) {
                    throw failure(GroupFailure.BANNED, "A group ban prevents joining or inviting this player.");
                }
            }
        }
    }

    @Override
    public CompletionStage<Set<UUID>> bannedPlayers(UUID groupId) {
        return supply(() -> {
            Set<UUID> result = new HashSet<>();
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT player_id FROM " + bansTable + " WHERE group_id = ?")) {
                statement.setString(1, groupId.toString());
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        result.add(UUID.fromString(rows.getString(1)));
                    }
                }
            }
            return Set.copyOf(result);
        });
    }

    @Override
    public CompletionStage<Set<UUID>> groupInvitees(UUID groupId, java.time.Instant now) {
        return supply(() -> {
            Set<UUID> result = new HashSet<>();
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT invited_id FROM " + invitesTable
                                 + " WHERE group_id = ? AND expires_at > ?")) {
                statement.setString(1, groupId.toString());
                statement.setLong(2, now.toEpochMilli());
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        result.add(UUID.fromString(rows.getString("invited_id")));
                    }
                }
            }
            return Set.copyOf(result);
        });
    }

    @Override
    public CompletionStage<Set<UUID>> groupInviteTargets(UUID groupId, UUID actor, Set<UUID> candidates, Instant now) {
        if (candidates.isEmpty()) return CompletableFuture.completedFuture(Set.of());
        // Each loaded player has a settings row. Resolve the list in one query, without loading entire rosters.
        var ids = List.copyOf(candidates);
        String placeholders = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        String sql = """
                SELECT s.player_id, friends.enabled, groups_only.enabled, contact.enabled,
                       EXISTS (SELECT 1 FROM %1$s peer JOIN %1$s mine ON mine.group_id = peer.group_id
                               WHERE peer.player_id = s.player_id AND mine.player_id = inviter.player_id) AS shared_group
                FROM %2$s s CROSS JOIN %1$s inviter
                LEFT JOIN %3$s friends ON friends.player_id = s.player_id AND friends.preference = 'invites-friends'
                LEFT JOIN %3$s groups_only ON groups_only.player_id = s.player_id AND groups_only.preference = 'invites-group'
                LEFT JOIN %3$s contact ON contact.player_id = s.player_id AND contact.preference = ?
                WHERE inviter.player_id = ? AND inviter.group_id = ?
                  AND s.group_invites_enabled AND s.player_id IN (%4$s)
                  AND NOT EXISTS (SELECT 1 FROM %1$s WHERE player_id = s.player_id AND group_id = inviter.group_id)
                  AND NOT EXISTS (SELECT 1 FROM %5$s WHERE player_id = s.player_id AND group_id = inviter.group_id)
                  AND NOT EXISTS (SELECT 1 FROM %6$s WHERE owner_id = s.player_id AND ignored_id = inviter.player_id)
                  AND NOT EXISTS (SELECT 1 FROM %7$s WHERE invited_id = s.player_id AND group_id = inviter.group_id AND expires_at > ?)
                  AND (SELECT COUNT(*) FROM %1$s WHERE player_id = s.player_id) < ?
                """.formatted(membersTable, settingsTable, preferencesTable, placeholders, bansTable, ignoresTable, invitesTable);
        return supply(() -> {
            var eligible = new HashSet<UUID>();
            String friend = RequestAudience.friend(actor);
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement query = connection.prepareStatement(sql)) {
                int i = 1;
                query.setString(i++, friend);
                query.setString(i++, actor.toString());
                query.setString(i++, groupId.toString());
                for (UUID id : ids) query.setString(i++, id.toString());
                query.setLong(i++, now.toEpochMilli());
                query.setInt(i, GroupAction.MAX_MEMBERSHIPS);
                try (ResultSet rows = query.executeQuery()) {
                    while (rows.next()) {
                        var prefs = Map.of("invites-friends", rows.getBoolean(2), "invites-group", rows.getBoolean(3),
                                friend, rows.getBoolean(4));
                        boolean shared = rows.getBoolean(5);
                        if (RequestAudience.read(prefs, "invites").allows(prefs, actor, () -> shared)) {
                            eligible.add(UUID.fromString(rows.getString(1)));
                        }
                    }
                }
            }
            return Set.copyOf(eligible);
        });
    }

    @Override
    public CompletionStage<Void> invite(
            UUID groupId,
            UUID inviterId,
            UUID invitedId,
            Instant expiresAt,
            Instant requireNewAt
    ) {
        return run(() -> transaction(connection -> {
            lockPlayer(connection, invitedId);
            var inviterGroups = findMemberships(connection, inviterId, true);
            if (inviterGroups.stream().noneMatch(m -> m.group().id().equals(groupId))) {
                throw failure(GroupFailure.NOT_MEMBER, "Inviter is not a member of that group");
            }
            checkBan(connection, groupId, invitedId);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT 1 FROM " + settingsTable + " WHERE player_id = ? AND group_invites_enabled"
                            + " AND NOT EXISTS (SELECT 1 FROM " + ignoresTable + " WHERE owner_id = ? AND ignored_id = ?)")) {
                statement.setString(1, invitedId.toString());
                statement.setString(2, invitedId.toString());
                statement.setString(3, inviterId.toString());
                try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next()) {
                        throw failure(GroupFailure.INVITES_DISABLED, "That player is not accepting invitations.");
                    }
                }
            }
            var invitedGroups = findMemberships(connection, invitedId, true);
            var prefs = preferences(connection, invitedId);
            if (!RequestAudience.read(prefs, "invites").allows(prefs, inviterId,
                    () -> RequestAudience.shared(inviterGroups, invitedGroups))) {
                throw failure(GroupFailure.INVITES_DISABLED, "That player is not accepting invitations.");
            }
            if (invitedGroups.stream().anyMatch(m -> m.group().id().equals(groupId))) {
                throw failure(GroupFailure.ALREADY_MEMBER, "That player is already in this group");
            }
            if (requireNewAt != null) {
                GroupAction.checkCapacity(invitedGroups, true, false);
                if (validInvite(connection, invitedId, groupId, requireNewAt.toEpochMilli(), true)) {
                    throw failure(GroupFailure.INVALID_TARGET, "That player already has an invitation.");
                }
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO %s (invited_id, group_id, inviter_id, expires_at)
                    VALUES (?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE
                        inviter_id = VALUE(inviter_id), expires_at = VALUE(expires_at)
                    """.formatted(invitesTable))) {
                statement.setString(1, invitedId.toString());
                statement.setString(2, groupId.toString());
                statement.setString(3, inviterId.toString());
                statement.setLong(4, expiresAt.toEpochMilli());
                statement.executeUpdate();
            }
            return null;
        }));
    }

    @Override
    public CompletionStage<Group> acceptInvite(
            UUID invitedId,
            String groupName,
            java.time.Instant now
    ) {
        return join(invitedId, groupName, null, false, true, now);
    }

    @Override
    public CompletionStage<Group> joinGroup(
            UUID playerId,
            String groupName,
            String password,
            boolean bypass,
            java.time.Instant now
    ) {
        return join(playerId, groupName, password, bypass, false, now);
    }

    private CompletionStage<Group> join(
            UUID playerId,
            String groupName,
            String password,
            boolean bypass,
            boolean requireInvite,
            java.time.Instant now
    ) {
        return supply(() -> {
            String normalized = GroupNames.normalize(groupName);
            StoredGroup verified = bypass || requireInvite || password == null ? null
                    : verifyPassword(playerId, normalized, password, now);
            try {
                return transaction(connection -> {
                    lockPlayer(connection, playerId);
                    StoredGroup stored = findStoredGroup(connection, normalized, true);
                    if (stored == null) {
                        throw failure(GroupFailure.NOT_FOUND, "That group does not exist");
                    }
                    List<GroupMembership> all = findMemberships(connection, playerId, true);
                    if (all.stream().anyMatch(m -> m.group().id().equals(stored.group().id()))) {
                        throw failure(GroupFailure.ALREADY_MEMBER, "Player is already in this group");
                    }
                    boolean invited = validInvite(
                            connection, playerId, stored.group().id(), now.toEpochMilli(), true);
                    if (requireInvite && !invited) {
                        throw failure(GroupFailure.INVITE_MISSING_OR_EXPIRED,
                                "Invite is missing or expired");
                    }
                    boolean allowed = stored.group().visibility() == GroupVisibility.PUBLIC
                            || bypass || invited;
                    if (!allowed && (stored.passwordHash() == null
                            || stored.passwordHash().isBlank())) {
                        throw failure(GroupFailure.INVITE_REQUIRED,
                                "This private group requires an invitation");
                    }
                    if (!allowed && !stored.equals(verified)) {
                        throw failure(GroupFailure.INVALID_PASSWORD,
                                "The group password is incorrect");
                    }
                    checkBan(connection, stored.group().id(), playerId);
                    insertMember(connection, playerId, stored.group().id(), GroupRole.MEMBER, all);
                    if (invited) {
                        deleteInvite(connection, playerId, stored.group().id());
                    }
                    return stored.group();
                });
            } catch (SQLException error) {
                if (isConstraintViolation(error) && memberExists(playerId, normalized)) {
                    throw failure(GroupFailure.ALREADY_MEMBER, "Player is already in this group");
                }
                throw error;
            }
        });
    }

    @Override
    public CompletionStage<GroupChange> manage(
            UUID actor, UUID groupId, GroupAction action, UUID target, String name) {
        return supply(() -> transaction(connection -> {
            if (action == GroupAction.TRANSFER || action == GroupAction.KICK || action == GroupAction.BAN) {
                lockPlayer(connection, target);
            } else {
                lockPlayer(connection, actor);
            }
            Group group = findMemberships(connection, actor, true).stream()
                    .filter(m -> m.group().id().equals(groupId)).findFirst().orElseThrow(() ->
                            failure(GroupFailure.NOT_MEMBER, "You are not in this group.")).group();
            Map<UUID, GroupRole> roles = roles(connection, groupId, true);
            action.validate(group, roles, actor, target, name);
            Set<UUID> affected = roles.keySet();
            boolean deleted = action == GroupAction.DISBAND;
            if (action == GroupAction.REVOKE) {
                if (!validInvite(connection, target, groupId, System.currentTimeMillis(), true)) {
                    throw failure(GroupFailure.INVITE_MISSING_OR_EXPIRED, "No pending invitation.");
                }
                deleteInvite(connection, target, groupId);
                return new GroupChange(group, Set.of(), false);
            }
            if (action == GroupAction.UNBAN || action == GroupAction.BAN) {
                boolean ban = action == GroupAction.BAN;
                String sql = ban ? "INSERT INTO " + bansTable + " (group_id, player_id) VALUES (?, ?)"
                        + " ON DUPLICATE KEY UPDATE player_id = VALUE(player_id)"
                        : "DELETE FROM " + bansTable + " WHERE group_id = ? AND player_id = ?";
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setString(1, groupId.toString());
                    statement.setString(2, target.toString());
                    if (statement.executeUpdate() == 0 && !ban) {
                        throw failure(GroupFailure.INVALID_TARGET, "That player is not banned.");
                    }
                }
                if (!ban) {
                    return new GroupChange(group, Set.of(), false);
                }
                deleteInvite(connection, target, groupId);
                if (!roles.containsKey(target)) {
                    return new GroupChange(group, Set.of(), false);
                }
            }
            if (deleted) {
                try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM " + groupsTable + " WHERE group_id = ?")) {
                    statement.setString(1, group.id().toString());
                    statement.executeUpdate();
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE " + settingsTable
                                + " SET active_channel = ? WHERE active_channel = ?")) {
                    statement.setString(1, defaultChannel);
                    statement.setString(2, GroupChannels.id(group.id()));
                    statement.executeUpdate();
                }
            } else if (action == GroupAction.KICK || action == GroupAction.BAN || action == GroupAction.LEAVE) {
                UUID playerId = action == GroupAction.LEAVE ? actor : target;
                affected = Set.of(playerId);
                try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM " + membersTable + " WHERE player_id = ? AND group_id = ?")) {
                    statement.setString(2, groupId.toString());
                    statement.setString(1, playerId.toString());
                    statement.executeUpdate();
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE " + settingsTable
                                + " SET active_channel = ? WHERE player_id = ? AND active_channel = ?")) {
                    statement.setString(1, defaultChannel);
                    statement.setString(2, playerId.toString());
                    statement.setString(3, GroupChannels.id(group.id()));
                    statement.executeUpdate();
                }
            } else if (action == GroupAction.RENAME) {
                String normalized = GroupNames.normalize(name);
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE " + groupsTable + " SET name = ?, normalized_name = ? WHERE group_id = ?")) {
                    statement.setString(1, name);
                    statement.setString(2, normalized);
                    statement.setString(3, groupId.toString());
                    statement.executeUpdate();
                } catch (SQLException error) {
                    if (isConstraintViolation(error)) {
                        throw failure(GroupFailure.NAME_TAKEN, "That group name is taken.");
                    }
                    throw error;
                }
                group = new Group(groupId, name, normalized, group.ownerId(), group.visibility(), group.passwordProtected(), group.tag(), group.colour());
            } else {
                if (action == GroupAction.TRANSFER) {
                    GroupAction.checkCapacity(findMemberships(connection, target, true), false, true);
                    try (PreparedStatement statement = connection.prepareStatement(
                            "UPDATE " + groupsTable + " SET owner_id = ? WHERE group_id = ?")) {
                        statement.setString(1, target.toString());
                        statement.setString(2, groupId.toString());
                        statement.executeUpdate();
                    }
                    updateRole(connection, groupId, actor, GroupRole.MEMBER);
                    group = new Group(groupId, group.name(), group.normalizedName(), target,
                            group.visibility(), group.passwordProtected(), group.tag(), group.colour());
                }
                updateRole(connection, groupId, target, action.newRole());
            }
            return new GroupChange(group, affected, deleted);
        }));
    }

    @Override
    public CompletionStage<Boolean> isIgnoring(UUID ownerId, UUID ignoredId) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT 1 FROM " + ignoresTable
                                 + " WHERE owner_id = ? AND ignored_id = ?")) {
                statement.setString(1, ownerId.toString());
                statement.setString(2, ignoredId.toString());
                try (ResultSet row = statement.executeQuery()) {
                    return row.next();
                }
            }
        });
    }

    @Override
    public CompletionStage<Set<UUID>> ignoredPlayers(UUID ownerId) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                return findIgnoredPlayers(connection, ownerId);
            }
        });
    }

    @Override
    public CompletionStage<Void> setIgnoring(UUID ownerId, UUID ignoredId, boolean ignored) {
        return run(() -> {
            try (Connection connection = dataSource.getConnection()) {
                if (ignored) {
                    try (PreparedStatement statement = connection.prepareStatement("""
                            INSERT INTO %s (owner_id, ignored_id, created_at)
                            VALUES (?, ?, ?)
                            ON DUPLICATE KEY UPDATE ignored_id = VALUE(ignored_id)
                            """.formatted(ignoresTable))) {
                        statement.setString(1, ownerId.toString());
                        statement.setString(2, ignoredId.toString());
                        statement.setLong(3, System.currentTimeMillis());
                        statement.executeUpdate();
                    }
                } else {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "DELETE FROM " + ignoresTable
                                    + " WHERE owner_id = ? AND ignored_id = ?")) {
                        statement.setString(1, ownerId.toString());
                        statement.setString(2, ignoredId.toString());
                        statement.executeUpdate();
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
        dataSource.close();
    }

    private void ensureSettings(
            Connection connection,
            UUID playerId,
            String requestedDefaultChannel
    ) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO %s (player_id, active_channel, direct_messages_enabled)
                VALUES (?, ?, TRUE)
                ON DUPLICATE KEY UPDATE player_id = VALUE(player_id)
                """.formatted(settingsTable))) {
            statement.setString(1, playerId.toString());
            statement.setString(2, requestedDefaultChannel);
            statement.executeUpdate();
        }
    }

    private void upsertPlayerName(
            Connection connection,
            UUID playerId,
            String username
    ) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO %s (player_id, username, updated_at)
                VALUES (?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    username = VALUE(username), updated_at = VALUE(updated_at)
                """.formatted(playersTable))) {
            statement.setString(1, playerId.toString());
            statement.setString(2, username);
            statement.setLong(3, System.currentTimeMillis());
            statement.executeUpdate();
        }
    }

    private void lockPlayer(Connection connection, UUID playerId) throws SQLException {
        ensureSettings(connection, playerId, defaultChannel);
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT player_id FROM " + settingsTable + " WHERE player_id = ? FOR UPDATE")) {
            statement.setString(1, playerId.toString());
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next()) {
                    throw new SQLException("MariaDB could not lock player state");
                }
            }
        }
    }

    private PlayerSettings requireSettings(Connection connection, UUID playerId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT active_channel, direct_messages_enabled FROM " + settingsTable
                        + " WHERE player_id = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet row = statement.executeQuery()) {
                if (!row.next()) {
                    throw new SQLException("MariaDB did not return player settings after upsert");
                }
                return new PlayerSettings(
                        playerId, row.getString("active_channel"),
                        row.getBoolean("direct_messages_enabled"));
            }
        }
    }

    private List<GroupMembership> findMemberships(
            Connection connection,
            UUID playerId,
            boolean lock
    ) throws SQLException {
        String sql = """
                SELECT g.group_id, g.name, g.normalized_name, g.owner_id, g.visibility,
                       g.password_hash, g.tag, g.colour, m.role, m.inactive
                FROM %s m
                JOIN %s g ON g.group_id = m.group_id
                WHERE m.player_id = ?%s
                """.formatted(membersTable, groupsTable, lock ? " FOR UPDATE" : "");
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, playerId.toString());
            try (ResultSet row = statement.executeQuery()) {
                List<GroupMembership> all = new ArrayList<>();
                while (row.next()) {
                    all.add(new GroupMembership(readStoredGroup(row).group(), playerId,
                            GroupRole.valueOf(row.getString("role")), row.getBoolean("inactive")));
                }
                return List.copyOf(all);
            }
        }
    }

    @Override
    public CompletionStage<Map<UUID, GroupRole>> groupRoles(UUID groupId) {
        return supply(() -> {
            try (Connection connection = dataSource.getConnection()) {
                return roles(connection, groupId, false);
            }
        });
    }

    private Map<UUID, GroupRole> roles(Connection connection, UUID groupId, boolean lock) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT player_id, role FROM " + membersTable + " WHERE group_id = ?" + (lock ? " FOR UPDATE" : ""))) {
            statement.setString(1, groupId.toString());
            Map<UUID, GroupRole> result = new LinkedHashMap<>();
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    result.put(UUID.fromString(rows.getString(1)), GroupRole.valueOf(rows.getString(2)));
                }
            }
            return Map.copyOf(result);
        }
    }

    private Set<UUID> findGroupMembers(Connection connection, UUID groupId) throws SQLException {
        Set<UUID> result = new HashSet<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT player_id FROM " + membersTable + " WHERE group_id = ?")) {
            statement.setString(1, groupId.toString());
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    result.add(UUID.fromString(rows.getString("player_id")));
                }
            }
        }
        return Set.copyOf(result);
    }

    private Set<UUID> findIgnoredPlayers(Connection connection, UUID ownerId) throws SQLException {
        Set<UUID> result = new HashSet<>();
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT ignored_id FROM " + ignoresTable + " WHERE owner_id = ?")) {
            statement.setString(1, ownerId.toString());
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    result.add(UUID.fromString(rows.getString("ignored_id")));
                }
            }
        }
        return Set.copyOf(result);
    }

    private StoredGroup findStoredGroup(
            Connection connection,
            String normalizedName,
            boolean lock
    ) throws SQLException {
        String sql = "SELECT group_id, name, normalized_name, owner_id, visibility, password_hash, tag, colour FROM "
                + groupsTable + " WHERE normalized_name = ?" + (lock ? " FOR UPDATE" : "");
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, normalizedName);
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? readStoredGroup(row) : null;
            }
        }
    }

    private static StoredGroup readStoredGroup(ResultSet row) throws SQLException {
        String passwordHash = row.getString("password_hash");
        return new StoredGroup(new Group(
                UUID.fromString(row.getString("group_id")),
                row.getString("name"),
                row.getString("normalized_name"),
                UUID.fromString(row.getString("owner_id")),
                GroupVisibility.valueOf(row.getString("visibility")),
                passwordHash != null && !passwordHash.isBlank(), row.getString("tag"), row.getString("colour")), passwordHash);
    }

    private void updateRole(Connection connection, UUID group, UUID player, GroupRole role) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE " + membersTable + " SET role = ? WHERE group_id = ? AND player_id = ?")) {
            statement.setString(1, role.name());
            statement.setString(2, group.toString());
            statement.setString(3, player.toString());
            statement.executeUpdate();
        }
    }

    private void insertMember(
            Connection connection,
            UUID playerId,
            UUID groupId,
            GroupRole role,
            List<GroupMembership> all
    ) throws SQLException {
        GroupAction.checkCapacity(all, true, role == GroupRole.OWNER);
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO " + membersTable
                        + " (player_id, group_id, role, joined_at, inactive) VALUES (?, ?, ?, ?, ?)")) {
            statement.setString(1, playerId.toString());
            statement.setString(2, groupId.toString());
            statement.setString(3, role.name());
            statement.setLong(4, System.currentTimeMillis());
            statement.setBoolean(5, all.stream().anyMatch(m -> !m.inactive()));
            statement.executeUpdate();
        }
    }

    /** Release the connection before hashing. The transaction rechecks the invite, membership, group ID and hash. */
    private StoredGroup verifyPassword(UUID player, String name, String password, java.time.Instant now)
            throws SQLException {
        StoredGroup candidate;
        try (Connection connection = dataSource.getConnection()) {
            candidate = findStoredGroup(connection, name, false);
            if (candidate == null || candidate.group().visibility() == GroupVisibility.PUBLIC
                    || candidate.passwordHash() == null
                    || validInvite(connection, player, candidate.group().id(), now.toEpochMilli(), false)) {
                return null;
            }
        }
        if (!passwords.allow(player, now)) {
            throw failure(GroupFailure.PASSWORD_RATE_LIMITED, "Too many group password attempts. Try again in a minute.");
        }
        return GroupPasswords.matches(password, candidate.passwordHash()) ? candidate : null;
    }

    private boolean validInvite(
            Connection connection,
            UUID invitedId,
            UUID groupId,
            long now,
            boolean lock
    ) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM " + invitesTable
                        + " WHERE invited_id = ? AND group_id = ? AND expires_at > ?" + (lock ? " FOR UPDATE" : ""))) {
            statement.setString(1, invitedId.toString());
            statement.setString(2, groupId.toString());
            statement.setLong(3, now);
            try (ResultSet row = statement.executeQuery()) {
                if (row.next()) {
                    return true;
                }
            }
        }
        if (lock) {
            deleteInvite(connection, invitedId, groupId);
        }
        return false;
    }

    private void deleteInvite(Connection connection, UUID playerId, UUID groupId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM " + invitesTable + " WHERE invited_id = ? AND group_id = ?")) {
            statement.setString(1, playerId.toString());
            statement.setString(2, groupId.toString());
            statement.executeUpdate();
        }
    }

    private boolean memberExists(UUID playerId, String normalized) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT 1 FROM " + membersTable + " m JOIN " + groupsTable
                             + " g ON g.group_id = m.group_id WHERE m.player_id = ? AND g.normalized_name = ?")) {
            statement.setString(1, playerId.toString());
            statement.setString(2, normalized);
            try (ResultSet row = statement.executeQuery()) {
                return row.next();
            }
        }
    }

    private boolean groupNameExists(String normalizedName) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT 1 FROM " + groupsTable + " WHERE normalized_name = ?")) {
            statement.setString(1, normalizedName);
            try (ResultSet row = statement.executeQuery()) {
                return row.next();
            }
        }
    }

    private <T> T transaction(MariaDbTransaction<T> work) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            return MariaDbTransaction.run(connection, work);
        }
    }

    private <T> CompletionStage<T> supply(SqlSupplier<T> supplier) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return supplier.get();
                } catch (CompletionException error) {
                    throw error;
                } catch (SQLException | RuntimeException error) {
                    throw new CompletionException(error);
                }
            }, executor);
        } catch (RejectedExecutionException error) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "MariaDB work queue is full", error));
        }
    }

    private CompletionStage<Void> run(SqlRunnable operation) {
        return supply(() -> {
            operation.run();
            return null;
        });
    }

    private static boolean isConstraintViolation(SQLException error) {
        SQLException current = error;
        while (current != null) {
            if (current.getSQLState() != null && current.getSQLState().startsWith("23")) {
                return true;
            }
            current = current.getNextException();
        }
        return false;
    }

    private static GroupException failure(GroupFailure failure, String message) {
        return new GroupException(failure, message);
    }

    /** The connection pool, shared by the other MariaDB stores. It closes with this repository. */
    public javax.sql.DataSource dataSource() {
        return dataSource;
    }

    static String table(String name) {
        if (!name.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("Invalid MariaDB table name");
        }
        return "`" + name + "`";
    }
}
