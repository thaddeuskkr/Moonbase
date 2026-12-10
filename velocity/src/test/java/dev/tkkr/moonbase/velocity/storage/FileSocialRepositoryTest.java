package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.core.model.GroupVisibility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FileSocialRepositoryTest {
    @TempDir Path directory;

    @Test
    void preservesPrivateGroupsMembershipAndPreferencesAfterRestart() throws Exception {
        Path file = directory.resolve("social-state.json");
        UUID owner = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID ignored = UUID.randomUUID();
        var logger = LoggerFactory.getLogger(getClass());
        UUID group;
        try (var repository = new FileSocialRepository(file, "local", logger)) {
            group = repository.createGroup(owner, "Friends", GroupVisibility.PRIVATE, "password")
                    .toCompletableFuture().join().id();
            repository.invite(group, owner, member, Instant.now().plusSeconds(180)).toCompletableFuture().join();
            repository.recordPlayerName(member, "Member").toCompletableFuture().join();
            repository.setIgnoring(owner, ignored, true).toCompletableFuture().join();
            repository.setDirectMessagesEnabled(owner, false).toCompletableFuture().join();
        }
        try (var repository = new FileSocialRepository(file, "local", logger)) {
            assertEquals(group, repository.acceptInvite(member, "Friends", Instant.now()).toCompletableFuture().join().id());
            assertEquals(Set.of(owner, member), repository.groupMembers(group).toCompletableFuture().join());
            assertEquals("Member", repository.playerNames(Set.of(member)).toCompletableFuture().join().get(member));
            assertTrue(repository.isIgnoring(owner, ignored).toCompletableFuture().join());
            assertFalse(repository.settings(owner, "local").toCompletableFuture().join().directMessagesEnabled());
        }
    }
}
