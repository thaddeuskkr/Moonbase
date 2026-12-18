package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.RequestAudience;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupFailure;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.service.GroupChannels;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MariaDbSocialRepositoryIntegrationTest extends MariaDbIntegrationTest {
    @Test
    void friendsAreAtomicAndMigrationPreservesOnlyReciprocalGrants() throws Exception {
        GroupManagementTest.checkFriends(repository);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        var send = repository.friendship(a, b, Friendship.REQUEST);
        var reverse = repository.friendship(b, a, Friendship.REQUEST);
        assertEquals(Set.of(Friendship.Result.CHANGED, Friendship.Result.PENDING),
                Set.of(send.toCompletableFuture().join(), reverse.toCompletableFuture().join()));
        boolean incoming = Friendship.ListKind.RECEIVED.players(repository.preferences(a).toCompletableFuture().join()).contains(b);
        repository.friendship(incoming ? a : b, incoming ? b : a, Friendship.ACCEPT).toCompletableFuture().join();
        repository.close();
        try (var connection = DriverManager.getConnection(config.jdbcUrl, config.username, config.password);
             var statement = connection.prepareStatement("INSERT INTO " + config.tablePrefix + "_preferences VALUES (?, ?, TRUE)")) {
            statement.setString(1, a.toString());
            statement.setString(2, "friend-" + c);
            statement.executeUpdate();
        }
        repository = new MariaDbSocialRepository(config, "global");
        var prefs = repository.preferences(a).toCompletableFuture().join();
        assertEquals(Set.of(c), Friendship.ListKind.PREVIOUS.players(prefs));
        assertEquals(Set.of(b), Friendship.ListKind.FRIENDS.players(prefs));
    }

    @Test
    void managementAndLimits() {
        GroupManagementTest.checkManagement(repository);
        GroupManagementTest.checkLimits(repository);
        GroupManagementTest.checkInvitations(repository);
    }

    @Test
    void remoteKickRevokesRoutingAndPublicTagWithoutMessagingTransport() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        var group = repository.createGroup(owner, "Builders", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        repository.joinGroup(member, "Builders", null, false, Instant.now()).toCompletableFuture().join();
        try (var other = new MariaDbSocialRepository(config, "global")) {
            var channels = new ChannelRegistry(List.of(new ChannelDefinition("global", "Global", ChannelScope.GLOBAL,
                    "send", "receive", "bypass", List.of(), "<message>")));
            var states = new PlayerStateService(other, channels, "global", true);
            for (UUID id : List.of(owner, member)) {
                states.activate(id);
                states.load(id).toCompletableFuture().join();
            }
            assertTrue(states.publicGroup(member).toCompletableFuture().join().isPresent());
            assertTrue(states.groupState(member).toCompletableFuture().join().isPresent());
            states.setAudience(owner, "visits", RequestAudience.GROUP).toCompletableFuture().join();
            states.setAudience(owner, "summons", RequestAudience.FRIENDS).toCompletableFuture().join();
            var directions = states.teleportFilter(member, List.of(owner)).toCompletableFuture().join();
            assertTrue(directions.test(owner, "visits"));
            assertFalse(directions.test(owner, "summons"));
            repository.manage(owner, group.id(), GroupAction.KICK, member, null).toCompletableFuture().join();
            repository.friendship(member, owner, Friendship.REQUEST).toCompletableFuture().join();
            repository.friendship(owner, member, Friendship.ACCEPT).toCompletableFuture().join();
            directions = states.teleportFilter(member, List.of(owner)).toCompletableFuture().join();
            assertFalse(directions.test(owner, "visits"));
            assertTrue(directions.test(owner, "summons"));
            repository.friendship(member, owner, Friendship.REMOVE).toCompletableFuture().join();
            assertFalse(states.teleportFilter(member, List.of(owner)).toCompletableFuture().join().test(owner, "summons"));
            assertTrue(states.groupState(member, group.id()).toCompletableFuture().join().isEmpty());
            assertTrue(states.publicGroup(member).toCompletableFuture().join().isEmpty());
            assertEquals(Set.of(owner), states.groupState(owner).toCompletableFuture().join().orElseThrow().members());
        }
    }

    @Test
    void upgradesLegacyPrimaryKeyWithExistingGroupChannel() throws Exception {
        UUID player = UUID.randomUUID();
        var original = repository.createGroup(player, "Original", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        repository.setActiveGroupChannel(player, original.id()).toCompletableFuture().join();
        repository.close();
        try (Connection connection = DriverManager.getConnection(config.jdbcUrl, config.username, config.password);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("ALTER TABLE " + config.tablePrefix
                    + "_player_settings DROP COLUMN group_invites_enabled");
            statement.executeUpdate("ALTER TABLE " + config.tablePrefix
                    + "_group_members DROP COLUMN inactive, DROP PRIMARY KEY, ADD PRIMARY KEY (player_id)");
        }
        repository = new MariaDbSocialRepository(config, "global");
        repository.createGroup(player, "Second", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        var state = repository.loadPlayerState(player, "global").toCompletableFuture().join();
        assertEquals(2, state.memberships().size());
        assertEquals(original, state.groupMembership().orElseThrow().group());
        assertEquals(GroupChannels.id(original.id()), state.settings().activeChannel());
    }

    @Test
    void loadsACompleteSocialSnapshotAndPersistsPreferences() {
        UUID player = UUID.randomUUID();
        UUID ignored = UUID.randomUUID();

        repository.settings(player, "global").toCompletableFuture().join();
        repository.setDirectMessagesEnabled(player, false).toCompletableFuture().join();
        repository.setActiveChannel(player, "local").toCompletableFuture().join();
        repository.setIgnoring(player, ignored, true).toCompletableFuture().join();
        var group = repository.createGroup(
                player, "Builders", GroupVisibility.PUBLIC, null).toCompletableFuture().join();

        var snapshot = repository.loadPlayerState(player, "BuilderOne", "global")
                .toCompletableFuture().join();

        assertEquals("local", snapshot.settings().activeChannel());
        assertFalse(snapshot.settings().directMessagesEnabled());
        assertTrue(snapshot.ignoredPlayers().contains(ignored));
        assertEquals(group.id(), snapshot.groupMembership().orElseThrow().group().id());
        assertEquals(Set.of(player), snapshot.groupMembers());
        assertEquals(Map.of(player, "BuilderOne"), repository.playerNames(Set.of(player, ignored))
                .toCompletableFuture().join());

        repository.recordPlayerName(player, "BuilderRenamed").toCompletableFuture().join();

        assertEquals(Map.of(player, "BuilderRenamed"), repository.playerNames(Set.of(player))
                .toCompletableFuture().join());
    }

    @Test
    void passwordLimitDoesNotBlockInvitedMembers() {
        UUID owner = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        Instant now = Instant.now();
        var group = repository.createGroup(owner, "Staff", GroupVisibility.PRIVATE, "correct-horse")
                .toCompletableFuture().join();
        for (int i = 0; i < 5; i++) {
            assertThrows(CompletionException.class,
                    () -> repository.joinGroup(player, "staff", "incorrect", false, now).toCompletableFuture().join());
        }
        var blocked = assertThrows(CompletionException.class,
                () -> repository.joinGroup(player, "staff", "correct-horse", false, now).toCompletableFuture().join());
        assertEquals(GroupFailure.PASSWORD_RATE_LIMITED, assertInstanceOf(GroupException.class, blocked.getCause()).failure());
        repository.invite(group.id(), owner, player, now.plusSeconds(60)).toCompletableFuture().join();
        assertEquals(group, repository.joinGroup(player, "staff", "ignored", false, now).toCompletableFuture().join());
    }

    @Test
    void groupRulesAndDisbandAreAtomic() {
        UUID owner = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID duplicateNameOwner = UUID.randomUUID();
        UUID expiredInvitee = UUID.randomUUID();
        UUID memberInvitee = UUID.randomUUID();
        var group = repository.createGroup(
                owner, "PrivateTeam", GroupVisibility.PRIVATE, "correct-horse")
                .toCompletableFuture().join();

        CompletionException duplicateName = assertThrows(CompletionException.class, () -> repository
                .createGroup(duplicateNameOwner, "PRIVATETEAM", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join());
        assertEquals(GroupFailure.NAME_TAKEN,
                assertInstanceOf(GroupException.class, duplicateName.getCause()).failure());
        repository.createGroup(owner, "Second", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        assertEquals(2, repository.memberships(owner).toCompletableFuture().join().size());

        CompletionException badPassword = assertThrows(CompletionException.class, () -> repository
                .joinGroup(member, "privateteam", "wrong-password", false, Instant.now())
                .toCompletableFuture().join());
        assertEquals(GroupFailure.INVALID_PASSWORD,
                assertInstanceOf(GroupException.class, badPassword.getCause()).failure());

        repository.invite(group.id(), owner, expiredInvitee, Instant.now().minusSeconds(1))
                .toCompletableFuture().join();
        assertEquals(java.util.Set.of(), repository.groupInvitees(group.id(), Instant.now())
                .toCompletableFuture().join());
        CompletionException expiredInvite = assertThrows(CompletionException.class, () -> repository
                .acceptInvite(expiredInvitee, "privateteam", Instant.now())
                .toCompletableFuture().join());
        assertEquals(GroupFailure.INVITE_MISSING_OR_EXPIRED,
                assertInstanceOf(GroupException.class, expiredInvite.getCause()).failure());

        repository.invite(group.id(), owner, member, Instant.now().plusSeconds(60))
                .toCompletableFuture().join();
        assertEquals(java.util.Set.of(member), repository.groupInvitees(group.id(), Instant.now())
                .toCompletableFuture().join());
        repository.acceptInvite(member, "PRIVATEteam", Instant.now())
                .toCompletableFuture().join();
        assertEquals(java.util.Set.of(), repository.groupInvitees(group.id(), Instant.now())
                .toCompletableFuture().join());
        repository.invite(group.id(), member, memberInvitee, Instant.now().plusSeconds(60))
                .toCompletableFuture().join();
        assertEquals(java.util.Set.of(memberInvitee),
                repository.groupInvitees(group.id(), Instant.now()).toCompletableFuture().join());
        repository.setActiveChannel(owner, GroupChannels.id(group.id())).toCompletableFuture().join();
        repository.setActiveChannel(member, GroupChannels.id(group.id())).toCompletableFuture().join();

        var leave = repository.manage(owner, group.id(), GroupAction.DISBAND, owner, group.name()).toCompletableFuture().join();

        assertTrue(leave.deleted());
        assertEquals(java.util.Set.of(owner, member), leave.affectedMembers());
        assertTrue(repository.groupByName("privateteam").toCompletableFuture().join().isEmpty());
        assertTrue(repository.groupForMember(member).toCompletableFuture().join().isEmpty());
        assertEquals("global", repository.settings(owner, "global")
                .toCompletableFuture().join().activeChannel());
        assertEquals("global", repository.settings(member, "global")
                .toCompletableFuture().join().activeChannel());
    }

    @Test
    void concurrentJoinsCannotDuplicateAMembership() {
        UUID firstOwner = UUID.randomUUID();
        UUID secondOwner = UUID.randomUUID();
        UUID joiningPlayer = UUID.randomUUID();
        repository.createGroup(firstOwner, "First", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join();
        repository.createGroup(secondOwner, "Second", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join();

        var first = repository.joinGroup(
                joiningPlayer, "first", null, false, Instant.now()).toCompletableFuture();
        var second = repository.joinGroup(
                joiningPlayer, "first", null, false, Instant.now()).toCompletableFuture();
        int successes = (first.handle((value, error) -> error == null ? 1 : 0).join())
                + (second.handle((value, error) -> error == null ? 1 : 0).join());

        assertEquals(1, successes);
        CompletionException loser = assertThrows(CompletionException.class,
                () -> (first.isCompletedExceptionally() ? first : second).join());
        assertEquals(GroupFailure.ALREADY_MEMBER,
                assertInstanceOf(GroupException.class, loser.getCause()).failure());
        assertTrue(repository.groupForMember(joiningPlayer).toCompletableFuture().join().isPresent());
    }
}
