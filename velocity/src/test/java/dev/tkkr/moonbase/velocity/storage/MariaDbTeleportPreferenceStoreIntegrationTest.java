package dev.tkkr.moonbase.velocity.storage;

import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

import java.sql.Connection;
import java.sql.Statement;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MariaDbTeleportPreferenceStoreIntegrationTest extends MariaDbIntegrationTest {
    private MariaDbTeleportPreferenceStore store() throws Exception {
        return new MariaDbTeleportPreferenceStore(repository.dataSource(), config, NOPLogger.NOP_LOGGER);
    }

    @Test
    void remoteRemovalRevokesIndividualConsentDuringAnActiveLogin() throws Exception {
        UUID owner = UUID.randomUUID(), visitor = UUID.randomUUID();
        try (var local = store(); var remote = store()) {
            local.load(owner);
            local.trust(owner, visitor, true).toCompletableFuture().join();
            assertTrue(local.accepts(owner, visitor, false).toCompletableFuture().join());
            assertFalse(local.accepts(owner, visitor, true).toCompletableFuture().join());

            remote.trust(owner, visitor, false).toCompletableFuture().join();
            assertFalse(local.accepts(owner, visitor, false).toCompletableFuture().join());
            assertTrue(local.get(owner).trusted().isEmpty());
        }
    }

    @Test
    void concurrentTrustChangesPreserveBothTheRevocationAndTheNewGrant() throws Exception {
        UUID owner = UUID.randomUUID(), former = UUID.randomUUID(), visitor = UUID.randomUUID();
        try (var local = store(); var remote = store()) {
            local.load(owner);
            local.trust(owner, former, true).toCompletableFuture().join();
            var revoke = remote.trust(owner, former, false).toCompletableFuture();
            var add = local.trust(owner, visitor, true).toCompletableFuture();
            revoke.join();
            add.join();
            // Reload the committed list through the store's ordered worker.
            local.update(owner, false, true).toCompletableFuture().join();
            assertEquals(Set.of(visitor), local.get(owner).trusted());
        }
    }

    @Test
    void pendingTeleportPreferencesCannotGrantConsent() throws Exception {
        UUID id = UUID.randomUUID();
        var pool = repository.dataSource();
        try (var store = store()) {
            store.load(id);
            assertTrue(store.update(id, true, true).toCompletableFuture().join());
            assertTrue(store.autoAccept(id));
            // Hold all four connections so the next login cannot finish its read yet.
            try (var a = pool.getConnection(); var b = pool.getConnection();
                 var c = pool.getConnection(); var d = pool.getConnection()) {
                store.load(id);
                assertFalse(store.autoAccept(id));
                assertFalse(store.allowsTeleport(id));
            }
            store.trust(id, UUID.randomUUID(), false).toCompletableFuture().join();
            assertTrue(store.autoAccept(id));
            assertTrue(store.allowsTeleport(id));
        }
    }

    @Test
    void existingTeleportPreferencesSurviveTrustMigration() throws Exception {
        UUID owner = UUID.randomUUID(), visitor = UUID.randomUUID();
        String table = config.tablePrefix + "_teleport_preferences";
        try (Connection connection = repository.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE " + table + " (player_id CHAR(36) PRIMARY KEY,"
                    + " auto_accept BOOLEAN NOT NULL, teleport_enabled BOOLEAN NOT NULL, updated_at BIGINT NOT NULL)");
            statement.executeUpdate("INSERT INTO " + table + " VALUES ('" + owner + "', TRUE, FALSE, 0)");
        }
        try (var preferences = store()) {
            preferences.load(owner);
            preferences.trust(owner, visitor, true).toCompletableFuture().join();
            assertTrue(preferences.autoAccept(owner));
            assertFalse(preferences.allowsTeleport(owner));
            assertTrue(preferences.get(owner).trusted().contains(visitor));
            assertFalse(preferences.get(owner).accepts(visitor, false));
        }
    }

    @Test
    void teleportPreferencesFollowThePlayerBetweenProxies() throws Exception {
        UUID player = UUID.randomUUID();
        try (var one = store(); var two = store()) {
            UUID visitor = UUID.randomUUID();
            one.load(player);
            one.trust(player, visitor, true).toCompletableFuture().join();
            assertTrue(one.update(player, true, true).toCompletableFuture().join());
            assertFalse(one.update(player, false, false).toCompletableFuture().join());
            assertTrue(one.autoAccept(player));
            assertFalse(one.allowsTeleport(player));

            one.forget(player);
            two.load(player);
            assertTrue(two.update(player, false, null).toCompletableFuture().join());
            assertTrue(two.autoAccept(player));
            assertTrue(two.allowsTeleport(player));
            assertTrue(two.get(player).trusted().contains(visitor));
            two.trust(player, visitor, false).toCompletableFuture().join();
            assertTrue(two.get(player).trusted().isEmpty());
        }
    }
}
