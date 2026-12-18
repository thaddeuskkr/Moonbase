package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.velocity.config.AppConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Isolate each test in its own set of tables, including tests that reopen the repository. */
abstract class MariaDbIntegrationTest {
    AppConfig.MariaDb config;
    MariaDbSocialRepository repository;

    @BeforeEach
    void connect() throws Exception {
        var database = new AppConfig.MariaDb();
        database.jdbcUrl = requiredEnvironment("MOONBASE_TEST_MARIADB_URL");
        database.username = requiredEnvironment("MOONBASE_TEST_MARIADB_USERNAME");
        database.password = requiredEnvironment("MOONBASE_TEST_MARIADB_PASSWORD");
        database.tablePrefix = "moonbase_it_" + UUID.randomUUID().toString().substring(0, 8);
        database.maximumPoolSize = 4;
        database.minimumIdle = 0;
        database.workerThreads = 4;
        database.maxQueuedOperations = 64;
        config = database;
        repository = new MariaDbSocialRepository(config, "global");
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        assumeTrue(value != null && !value.isBlank(), name + " is not configured");
        return value;
    }

    @AfterEach
    void dropTables() throws Exception {
        if (repository != null) repository.close();
        if (config == null) return;
        var suffixes = List.of("mail", "player_activity", "playtime_days", "playtime", "activity_commits",
                "teleport_preferences", "preferences", "group_bans", "group_invites",
                "group_members", "ignores", "groups", "player_settings", "players");
        try (var connection = DriverManager.getConnection(config.jdbcUrl, config.username, config.password);
             var statement = connection.createStatement()) {
            String tables = suffixes.stream().map(suffix -> "`" + config.tablePrefix + "_" + suffix + "`")
                    .collect(Collectors.joining(", "));
            statement.executeUpdate("DROP TABLE IF EXISTS " + tables);
        }
    }
}
