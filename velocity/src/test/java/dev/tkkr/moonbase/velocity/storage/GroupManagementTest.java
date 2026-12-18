package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupFailure;
import dev.tkkr.moonbase.core.model.GroupRole;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.service.GroupChannels;
import dev.tkkr.moonbase.core.service.GroupPrivacy;
import dev.tkkr.moonbase.core.service.InMemorySocialRepository;
import dev.tkkr.moonbase.core.service.SocialRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;

import static org.junit.jupiter.api.Assertions.*;

class GroupManagementTest {
    @Test
    void localGroupRules() {
        checkManagement(new InMemorySocialRepository());
        checkLimits(new InMemorySocialRepository());
        checkInvitations(new InMemorySocialRepository());
    }

    static void checkManagement(SocialRepository db) {
        UUID owner = UUID.randomUUID(), manager = UUID.randomUUID(), member = UUID.randomUUID();
        var first = await(db.createGroup(owner, "Friends", GroupVisibility.PRIVATE, "password"));
        UUID id = first.id();
        var second = await(db.createGroup(owner, "Builders", GroupVisibility.PUBLIC, null));
        await(db.joinGroup(manager, "Friends", "password", false, Instant.now()));
        await(db.joinGroup(member, "Builders", null, false, Instant.now()));
        await(db.invite(id, manager, member, Instant.now().plusSeconds(120)));
        await(db.acceptInvite(member, "Friends", Instant.now()));
        assertEquals(first, await(db.groupForMember(owner)).orElseThrow().group());
        assertEquals(second, await(db.groupForMember(member)).orElseThrow().group());
        await(db.selectGroup(owner, second.id(), false));
        assertEquals("global", await(db.settings(owner, "global")).activeChannel());
        await(db.setActiveGroupChannel(owner, second.id()));
        await(db.selectGroup(owner, id, false));
        assertEquals(GroupChannels.id(id), await(db.settings(owner, "global")).activeChannel());

        denied(GroupFailure.OWNER_LEAVE, db.manage(owner, id, GroupAction.LEAVE, owner, null));
        denied(GroupFailure.NOT_AUTHORIZED, db.manage(manager, id, GroupAction.KICK, member, null));
        await(db.manage(owner, id, GroupAction.PROMOTE, manager, null));
        denied(GroupFailure.INVALID_TARGET, db.manage(manager, id, GroupAction.KICK, owner, null));
        denied(GroupFailure.NOT_AUTHORIZED, db.manage(manager, id, GroupAction.DISBAND, manager, "Friends"));
        await(db.manage(owner, id, GroupAction.PROMOTE, member, null));
        denied(GroupFailure.INVALID_TARGET, db.manage(manager, id, GroupAction.KICK, member, null));
        await(db.manage(owner, id, GroupAction.DEMOTE, member, null));
        await(db.manage(manager, id, GroupAction.KICK, member, null));
        assertEquals(second, await(db.groupForMember(member)).orElseThrow().group());
        denied(GroupFailure.NAME_TAKEN, db.manage(owner, id, GroupAction.RENAME, owner, "BUILDERS"));
        var style = new dev.tkkr.moonbase.core.service.GroupUpdate.Appearance(true, "B42");
        denied(GroupFailure.NOT_OWNER, db.updateGroup(manager, id, style));
        await(db.updateGroup(owner, id, style));
        await(db.updateGroup(owner, id, new dev.tkkr.moonbase.core.service.GroupUpdate.Appearance(false, "aqua")));
        await(db.manage(owner, id, GroupAction.RENAME, owner, "Team"));
        assertTrue(await(db.groupByName("Friends")).isEmpty());
        denied(GroupFailure.NOT_FOUND, db.manage(owner, id, GroupAction.DISBAND, owner, "Friends"));
        assertEquals(id, await(db.joinGroup(member, "Team", "password", false, Instant.now())).id());
        await(db.manage(owner, id, GroupAction.TRANSFER, manager, null));
        assertEquals(Map.of(manager, GroupRole.OWNER, owner, GroupRole.MEMBER, member, GroupRole.MEMBER),
                await(db.groupRoles(id)));
        assertEquals("B42 · Team", await(db.groupForMember(manager)).orElseThrow().group().label());
        assertEquals("aqua", await(db.groupByName("Team")).orElseThrow().colour());
        assertEquals(manager, await(db.groupByName("Team")).orElseThrow().ownerId());
        denied(GroupFailure.NOT_AUTHORIZED, db.manage(owner, id, GroupAction.DISBAND, owner, "Team"));
        await(db.manage(manager, id, GroupAction.DISBAND, manager, "Team"));
        assertEquals("global", await(db.settings(owner, "global")).activeChannel());
        assertTrue(await(db.groupForMember(owner)).isEmpty());
        assertEquals(1, await(db.memberships(owner)).size());
        assertEquals(second, await(db.groupForMember(member)).orElseThrow().group());
    }

    static void checkInvitations(SocialRepository db) {
        UUID owner = UUID.randomUUID(), manager = UUID.randomUUID(), guest = UUID.randomUUID();
        Instant now = Instant.now();
        var group = await(db.createGroup(owner, "Crew", GroupVisibility.PRIVATE, "original"));
        UUID id = group.id();
        await(db.recordPlayerName(guest, "Offline"));
        assertEquals(guest, await(db.knownPlayer("offline")).orElseThrow());
        assertTrue(await(db.listGroups(false)).stream().noneMatch(g -> g.id().equals(id)));
        await(db.joinGroup(manager, "Crew", "original", false, now));
        denied(GroupFailure.NOT_OWNER, db.changePrivacy(manager, id, privacy("privacy public")));
        await(db.changePrivacy(owner, id, privacy("listing on")));
        assertTrue(await(db.listGroups(false)).stream().anyMatch(g -> g.id().equals(id) && g.passwordProtected()));
        await(db.changePrivacy(owner, id, privacy("password rotated")));
        denied(GroupFailure.INVALID_PASSWORD, db.joinGroup(guest, "Crew", "original", false, now));
        await(db.joinGroup(guest, "Crew", "rotated", false, now));
        await(db.manage(guest, id, GroupAction.LEAVE, guest, null));
        await(db.changePrivacy(owner, id, privacy("privacy invite-only")));
        assertTrue(await(db.listGroups(false)).stream().noneMatch(g -> g.id().equals(id)));
        denied(GroupFailure.INVITE_REQUIRED, db.joinGroup(guest, "Crew", "rotated", false, now));
        denied(GroupFailure.PASSWORD_REQUIRED, db.changePrivacy(owner, id, privacy("listing on")));
        await(db.setPreference(guest, "sounds", false));
        await(db.setPreference(guest, "group-" + id, false));
        await(db.setPreference(guest, "sounds", true));
        assertEquals(java.util.Map.of("sounds", true, "group-" + id, false), await(db.preferences(guest)));
        assertTrue(await(db.invitesEnabled(guest)));
        await(db.setInvitesEnabled(guest, false));
        assertEquals(false, await(db.invitesEnabled(guest)));
        denied(GroupFailure.INVITES_DISABLED, db.invite(id, owner, guest, now.plusSeconds(300)));
        await(db.setInvitesEnabled(guest, true));
        await(db.setIgnoring(guest, owner, true));
        denied(GroupFailure.INVITES_DISABLED, db.invite(id, owner, guest, now.plusSeconds(300)));
        await(db.invite(id, manager, guest, now.plusSeconds(300)));
        assertEquals(manager, await(db.invitations(guest, now)).getFirst().inviter());
        await(db.manage(owner, id, GroupAction.RENAME, owner, "CrewTwo"));
        assertEquals("CrewTwo", await(db.invitations(guest, now)).getFirst().group().name());
        await(db.declineInvite(guest, "crewtwo", now));
        assertTrue(await(db.invitations(guest, now)).isEmpty());
        await(db.invite(id, manager, guest, now.plusSeconds(300)));
        denied(GroupFailure.NOT_AUTHORIZED, db.manage(manager, id, GroupAction.REVOKE, guest, null));
        await(db.manage(owner, id, GroupAction.PROMOTE, manager, null));
        await(db.manage(manager, id, GroupAction.REVOKE, guest, null));
        denied(GroupFailure.INVITE_MISSING_OR_EXPIRED, db.acceptInvite(guest, "CrewTwo", now));
        await(db.invite(id, manager, guest, now.plusSeconds(300)));
        denied(GroupFailure.NOT_AUTHORIZED, db.manage(manager, id, GroupAction.BAN, guest, null));
        await(db.manage(owner, id, GroupAction.BAN, guest, null));
        assertTrue(await(db.invitations(guest, now)).isEmpty());
        denied(GroupFailure.BANNED, db.invite(id, manager, guest, now.plusSeconds(300)));
        await(db.changePrivacy(owner, id, privacy("privacy public")));
        denied(GroupFailure.BANNED, db.joinGroup(guest, "CrewTwo", null, true, now));
        await(db.manage(owner, id, GroupAction.UNBAN, guest, null));
        await(db.joinGroup(guest, "CrewTwo", null, false, now));
        await(db.setActiveGroupChannel(guest, id));
        await(db.manage(owner, id, GroupAction.BAN, guest, null));
        assertTrue(await(db.memberships(guest)).isEmpty());
        assertEquals("global", await(db.settings(guest, "global")).activeChannel());
        assertTrue(await(db.bannedPlayers(id)).contains(guest));
        await(db.manage(owner, id, GroupAction.UNBAN, guest, null));
        await(db.invite(id, manager, guest, now.plusSeconds(300)));
        assertTrue(await(db.invitations(guest, now.plusSeconds(300))).isEmpty());
    }

    private static GroupPrivacy privacy(String command) {
        return GroupPrivacy.parse(command.split(" "));
    }

    static void checkLimits(SocialRepository db) {
        UUID player = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            await(db.createGroup(player, "Owned" + i, GroupVisibility.PUBLIC, null));
        }
        denied(GroupFailure.OWNER_LIMIT, db.createGroup(player, "Fourth", GroupVisibility.PUBLIC, null));
        assertTrue(await(db.groupByName("Fourth")).isEmpty());
        for (int i = 0; i < 7; i++) {
            UUID other = UUID.randomUUID();
            var group = await(db.createGroup(other, "Other" + i, GroupVisibility.PUBLIC, null));
            await(db.joinGroup(player, group.name(), null, false, Instant.now()));
            denied(GroupFailure.OWNER_LIMIT, db.manage(other, group.id(), GroupAction.TRANSFER, player, null));
        }
        await(db.createGroup(UUID.randomUUID(), "Extra", GroupVisibility.PUBLIC, null));
        denied(GroupFailure.MEMBER_LIMIT, db.joinGroup(player, "Extra", null, false, Instant.now()));
        assertEquals(10, await(db.memberships(player)).size());
    }

    private static <T> T await(CompletionStage<T> stage) {
        return stage.toCompletableFuture().join();
    }

    private static void denied(GroupFailure expected, CompletionStage<?> operation) {
        var error = assertThrows(CompletionException.class, () -> await(operation));
        assertEquals(expected, assertInstanceOf(GroupException.class, error.getCause()).failure());
    }
}
