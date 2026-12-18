package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.RequestAudience;
import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupFailure;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.service.StandaloneSocialRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;

class FileSocialRepositoryTest {
    @TempDir Path directory;

    @Test
    void upgradesLegacyPlayerKeysAndKeepsTheSelectionAfterAnotherRestart() throws Exception {
        Path file = directory.resolve("legacy.json");
        UUID player = UUID.randomUUID();
        UUID original = UUID.randomUUID();
        var logger = LoggerFactory.getLogger(getClass());
        String group = """
                {"id":"%s","name":"Original","normalizedName":"original","ownerId":"%s",
                 "visibility":"PUBLIC","passwordProtected":false}
                """.formatted(original, player);
        java.nio.file.Files.writeString(file, """
                {"revision":1,"settings":{},"names":{},"groups":{"%s":{"group":%s,"passwordHash":null}},
                 "memberships":{"%s":{"group":%s,"memberId":"%s","role":"OWNER"}},"invites":{},"ignores":{}}
                """.formatted(original, group, player, group, player));
        UUID selected;
        try (var repository = new FileSocialRepository(file, "local", logger)) {
            selected = repository.createGroup(player, "Other", GroupVisibility.PUBLIC, null).toCompletableFuture().join().id();
            assertEquals(original, repository.groupForMember(player).toCompletableFuture().join().orElseThrow().group().id());
            repository.selectGroup(player, selected, false).toCompletableFuture().join();
        }
        try (var repository = new FileSocialRepository(file, "local", logger)) {
            assertEquals(2, repository.memberships(player).toCompletableFuture().join().size());
            assertEquals(selected, repository.groupForMember(player).toCompletableFuture().join().orElseThrow().group().id());
        }
    }

    @Test
    void standaloneReadsOldMemberEntriesAndPreservesBothMemberships() throws Exception {
        Path file = directory.resolve("chat-state.properties");
        UUID player = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        java.nio.file.Files.writeString(file, "group." + id + "=Old old " + player + " PUBLIC \n"
                + "member." + player + "=" + id + " OWNER\n");
        var standalone = new StandaloneSocialRepository(file);
        standalone.createGroup(player, "Other", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        standalone.save();
        var reopened = new StandaloneSocialRepository(file);
        assertEquals(2, reopened.memberships(player).toCompletableFuture().join().size());
        assertEquals(id, reopened.groupForMember(player).toCompletableFuture().join().orElseThrow().group().id());
    }

    @Test
    void oldContactsArePrivateAndCannotGrantAccess() throws Exception {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Path properties = directory.resolve("old.properties");
        java.nio.file.Files.writeString(properties, "preference." + a + "\\:friend-" + b + "=true\n");
        var db = new StandaloneSocialRepository(properties);
        var saved = db.preferences(a).toCompletableFuture().join();
        assertEquals(Set.of(b), Friendship.ListKind.PREVIOUS.players(saved));
        assertTrue(RequestAudience.friends(saved).isEmpty());
        assertTrue(db.preferences(b).toCompletableFuture().join().isEmpty());
    }

    @Test
    void privacyInvitesBansAndOptOutSurviveRestartInBothFileFormats() throws Exception {
        Path file = directory.resolve("social-state.json");
        Path properties = directory.resolve("chat-state.properties");
        UUID owner = UUID.randomUUID(), optedOut = UUID.randomUUID(), banned = UUID.randomUUID(), invited = UUID.randomUUID();
        var logger = LoggerFactory.getLogger(getClass());
        var standalone = new StandaloneSocialRepository(properties);
        try (var local = new FileSocialRepository(file, "global", logger)) {
            for (var db : List.of(standalone, local)) {
                var group = db.createGroup(owner, "Team", GroupVisibility.INVITE_ONLY, null).toCompletableFuture().join();
                db.setPreferences(invited, RequestAudience.BOTH.flags("summons")).toCompletableFuture().join();
                db.friendship(invited, owner, Friendship.REQUEST).toCompletableFuture().join();
                db.friendship(owner, invited, Friendship.ACCEPT).toCompletableFuture().join();
                db.friendship(invited, banned, Friendship.REQUEST).toCompletableFuture().join();
                db.setPreference(optedOut, "joins", false).toCompletableFuture().join();
                db.setPreference(optedOut, "group-" + group.id(), false).toCompletableFuture().join();
                db.setInvitesEnabled(optedOut, false).toCompletableFuture().join();
                db.manage(owner, group.id(), GroupAction.BAN, banned, null)
                        .toCompletableFuture().join();
                db.invite(group.id(), owner, invited, Instant.now().plusSeconds(600)).toCompletableFuture().join();
            }
            standalone.save();
        }
        try (var local = new FileSocialRepository(file, "global", logger)) {
            for (var db : List.of(new StandaloneSocialRepository(properties), local)) {
                var group = db.groupByName("Team").toCompletableFuture().join().orElseThrow();
                var saved = db.preferences(invited).toCompletableFuture().join();
                assertEquals(RequestAudience.BOTH, RequestAudience.read(saved, "summons"));
                assertEquals(java.util.Set.of(owner), RequestAudience.friends(saved));
                assertEquals(Set.of(banned), Friendship.ListKind.SENT.players(saved));
                assertEquals(Set.of(invited), Friendship.ListKind.RECEIVED.players(db.preferences(banned).toCompletableFuture().join()));
                assertEquals(GroupVisibility.INVITE_ONLY, group.visibility());
                assertEquals(java.util.Map.of("joins", false, "group-" + group.id(), false),
                        db.preferences(optedOut).toCompletableFuture().join());
                assertEquals(false, db.invitesEnabled(optedOut).toCompletableFuture().join());
                assertEquals(Set.of(banned), db.bannedPlayers(group.id()).toCompletableFuture().join());
                assertEquals(group, db.invitations(invited, Instant.now()).toCompletableFuture().join().getFirst().group());
                var blocked = assertThrows(CompletionException.class,
                        () -> db.invite(group.id(), owner, optedOut, Instant.now().plusSeconds(30)).toCompletableFuture().join());
                assertEquals(GroupFailure.INVITES_DISABLED,
                        assertInstanceOf(GroupException.class, blocked.getCause()).failure());
            }
        }
    }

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
