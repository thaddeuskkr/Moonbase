package dev.tkkr.moonbase.core.service;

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

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;

public class InMemorySocialRepository implements SocialRepository {
    protected record StoredGroup(Group group, String passwordHash) {
    }

    protected record Invite(UUID groupId, UUID inviterId, UUID invitedId, Instant expiresAt) {
    }

    private final Map<UUID, PlayerSettings> settings = new ConcurrentHashMap<>();
    private final Map<UUID, String> knownPlayerNames = new ConcurrentHashMap<>();
    private final Map<UUID, StoredGroup> groups = new ConcurrentHashMap<>();
    private final Map<String, UUID> groupNames = new ConcurrentHashMap<>();
    private final Map<UUID, Map<UUID, GroupMembership>> memberships = new HashMap<>();
    private final Map<UUID, Map<String, Boolean>> preferences = new HashMap<>();
    private final Set<UUID> invitesDisabled = new HashSet<>();
    private final Map<UUID, Set<UUID>> bans = new HashMap<>();
    private final Map<String, Invite> invites = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> ignores = new ConcurrentHashMap<>();
    private final GroupPasswords.Attempts passwords = new GroupPasswords.Attempts();
    private volatile String defaultChannel;
    private long revision;

    protected record Snapshot(long revision, Map<UUID, PlayerSettings> settings, Map<UUID, String> names,
                              Map<UUID, StoredGroup> groups, Map<String, GroupMembership> memberships,
                              Map<String, Invite> invites, Map<UUID, Set<UUID>> ignores,
                              Set<UUID> invitesDisabled, Map<UUID, Set<UUID>> bans,
                              Map<UUID, Map<String, Boolean>> preferences) {
    }

    protected synchronized Snapshot snapshotAfter(long saved) {
        if (saved == revision) {
            return null;
        }
        Map<UUID, Set<UUID>> ignoredPlayers = new HashMap<>();
        ignores.forEach((owner, players) -> ignoredPlayers.put(owner, Set.copyOf(players)));
        Map<String, GroupMembership> savedMembers = new HashMap<>();
        memberships.forEach((player, all) -> all.forEach((group, m) -> savedMembers.put(player + ":" + group, m)));
        Map<UUID, Set<UUID>> savedBans = new HashMap<>();
        bans.forEach((group, players) -> savedBans.put(group, Set.copyOf(players)));
        return new Snapshot(revision, Map.copyOf(settings), Map.copyOf(knownPlayerNames), Map.copyOf(groups),
                Map.copyOf(savedMembers), Map.copyOf(invites), Map.copyOf(ignoredPlayers),
                Set.copyOf(invitesDisabled), Map.copyOf(savedBans), Map.copyOf(preferences));
    }

    protected synchronized void restore(Snapshot snapshot) {
        settings.putAll(snapshot.settings());
        knownPlayerNames.putAll(snapshot.names());
        groups.putAll(snapshot.groups());
        groups.forEach((id, stored) -> groupNames.put(stored.group().normalizedName(), id));
        snapshot.memberships().values().forEach(this::putMember);
        invites.putAll(snapshot.invites());
        ignores.putAll(snapshot.ignores());
        if (snapshot.preferences() != null) {
            // Previous versions let either player add a contact without asking. Preserve only mutual grants.
            snapshot.preferences().forEach((id, values) -> {
                var migrated = new HashMap<>(values);
                for (UUID other : RequestAudience.friends(values)) {
                    if (!snapshot.preferences().getOrDefault(other, Map.of()).getOrDefault(RequestAudience.friend(id), false)) {
                        migrated.remove(RequestAudience.friend(other));
                        migrated.put(Friendship.ListKind.PREVIOUS.key(other), true);
                    }
                }
                preferences.put(id, Map.copyOf(migrated));
            });
        }
        if (snapshot.invitesDisabled() != null) {
            invitesDisabled.addAll(snapshot.invitesDisabled());
        }
        if (snapshot.bans() != null) {
            snapshot.bans().forEach((group, players) -> bans.put(group, new HashSet<>(players)));
        }
        revision = snapshot.revision();
    }

    public InMemorySocialRepository() {
        this("global");
    }

    public InMemorySocialRepository(String defaultChannel) {
        this.defaultChannel = defaultChannel;
    }

    @Override
    public void setDefaultChannel(String defaultChannel) {
        this.defaultChannel = defaultChannel;
    }

    @Override
    public synchronized CompletionStage<PlayerSettings> settings(UUID playerId, String requestedDefaultChannel) {
        return completed(settings.computeIfAbsent(playerId, id -> {
            revision++;
            return new PlayerSettings(id, requestedDefaultChannel, true);
        }));
    }

    @Override
    public synchronized CompletionStage<Void> recordPlayerName(UUID playerId, String username) {
        if (!username.equals(knownPlayerNames.put(playerId, username))) {
            revision++;
        }
        return completed(null);
    }

    @Override
    public CompletionStage<Map<UUID, String>> playerNames(Set<UUID> playerIds) {
        Map<UUID, String> result = new HashMap<>();
        playerIds.forEach(playerId -> {
            String username = knownPlayerNames.get(playerId);
            if (username != null) {
                result.put(playerId, username);
            }
        });
        return completed(Map.copyOf(result));
    }

    @Override
    public synchronized CompletionStage<Void> setActiveChannel(UUID playerId, String channelId) {
        settings.compute(playerId, (id, previous) -> new PlayerSettings(id, channelId,
                previous == null || previous.directMessagesEnabled()));
        revision++;
        return completed(null);
    }

    @Override
    public synchronized CompletionStage<Void> selectGroup(UUID playerId, UUID groupId, boolean changeChannel) {
        Map<UUID, GroupMembership> all = memberships.get(playerId);
        if (all == null || !all.containsKey(groupId)) {
            return failed(GroupFailure.NOT_MEMBER, "You are not in that group.");
        }
        all.replaceAll((id, m) -> new GroupMembership(m.group(), playerId, m.role(), !id.equals(groupId)));
        PlayerSettings previous = settings.get(playerId);
        if (changeChannel || previous != null && GroupChannels.groupId(previous.activeChannel()).isPresent()) {
            setActiveChannel(playerId, GroupChannels.id(groupId));
        }
        revision++;
        return completed(null);
    }

    @Override
    public synchronized CompletionStage<Boolean> compareAndSetActiveChannel(
            UUID playerId,
            String expectedChannelId,
            String channelId
    ) {
        java.util.concurrent.atomic.AtomicBoolean changed = new java.util.concurrent.atomic.AtomicBoolean();
        settings.computeIfPresent(playerId, (id, previous) -> {
            if (!previous.activeChannel().equals(expectedChannelId)) {
                return previous;
            }
            changed.set(true);
            revision++;
            return new PlayerSettings(id, channelId, previous.directMessagesEnabled());
        });
        return completed(changed.get());
    }

    @Override
    public synchronized CompletionStage<Void> setDirectMessagesEnabled(UUID playerId, boolean enabled) {
        settings.compute(playerId, (id, previous) -> new PlayerSettings(id,
                previous == null ? defaultChannel : previous.activeChannel(), enabled));
        revision++;
        return completed(null);
    }

    @Override
    public CompletionStage<Group> createGroup(
            UUID ownerId,
            String name,
            GroupVisibility visibility,
            String password
    ) {
        String normalizedName = GroupNames.normalize(name);
        String passwordHash = visibility.requiresPassword() ? GroupPasswords.hash(password) : null;
        return insertGroup(ownerId, name, visibility, normalizedName, passwordHash);
    }

    private synchronized CompletionStage<Group> insertGroup(UUID ownerId, String name, GroupVisibility visibility,
                                                            String normalizedName, String passwordHash) {
        try {
            GroupAction.checkCapacity(all(ownerId), true, true);
        } catch (GroupException error) {
            return CompletableFuture.failedFuture(error);
        }
        if (groupNames.containsKey(normalizedName)) {
            return failed(GroupFailure.NAME_TAKEN, "A group with that name already exists");
        }
        Group group = new Group(UUID.randomUUID(), name, normalizedName, ownerId, visibility,
                passwordHash != null);
        groups.put(group.id(), new StoredGroup(group, passwordHash));
        groupNames.put(normalizedName, group.id());
        putMember(new GroupMembership(group, ownerId, GroupRole.OWNER, hasSelection(ownerId)));
        revision++;
        return completed(group);
    }

    @Override
    public CompletionStage<Optional<Group>> groupByName(String name) {
        StoredGroup stored = storedByName(name);
        return completed(Optional.ofNullable(stored).map(StoredGroup::group));
    }

    @Override
    public CompletionStage<List<Group>> listGroups(boolean includePrivate) {
        return completed(groups.values().stream()
                .map(StoredGroup::group)
                .filter(group -> includePrivate || group.visibility().listed())
                .sorted(Comparator.comparing(Group::normalizedName))
                .toList());
    }

    private void putMember(GroupMembership member) {
        memberships.computeIfAbsent(member.memberId(), ignored -> new HashMap<>())
                .put(member.group().id(), member);
    }

    private List<GroupMembership> all(UUID player) {
        return List.copyOf(memberships.getOrDefault(player, Map.of()).values());
    }

    private boolean hasSelection(UUID player) {
        return all(player).stream().anyMatch(m -> !m.inactive());
    }

    @Override
    public synchronized CompletionStage<List<GroupMembership>> memberships(UUID player) {
        return completed(all(player));
    }

    private Map<UUID, GroupRole> roles(UUID groupId) {
        Map<UUID, GroupRole> result = new HashMap<>();
        memberships.forEach((player, all) -> {
            GroupMembership member = all.get(groupId);
            if (member != null) {
                result.put(player, member.role());
            }
        });
        return Map.copyOf(result);
    }

    @Override
    public synchronized CompletionStage<Map<UUID, GroupRole>> groupRoles(UUID groupId) {
        return completed(roles(groupId));
    }

    @Override
    public synchronized CompletionStage<Set<UUID>> groupMembers(UUID groupId) {
        return completed(roles(groupId).keySet());
    }

    @Override
    public CompletionStage<Optional<UUID>> knownPlayer(String username) {
        var ids = knownPlayerNames.entrySet().stream().filter(e -> username.equalsIgnoreCase(e.getValue()))
                .map(Map.Entry::getKey).limit(2).toList();
        return completed(ids.size() == 1 ? Optional.of(ids.getFirst()) : Optional.empty());
    }

    @Override
    public synchronized CompletionStage<GroupChange> updateGroup(UUID actor, UUID groupId, GroupUpdate change) {
        StoredGroup stored = groups.get(groupId);
        if (stored == null) {
            return failed(GroupFailure.NOT_FOUND, "That group does not exist.");
        }
        try {
            Group group = change.apply(stored.group(), actor);
            groups.put(groupId, new StoredGroup(group, change.passwordHash(stored.passwordHash())));
            Set<UUID> members = roles(groupId).keySet();
            for (UUID player : members) {
                GroupMembership old = memberships.get(player).get(groupId);
                putMember(new GroupMembership(group, player, old.role(), old.inactive()));
            }
            revision++;
            return completed(new GroupChange(group, members, false));
        } catch (GroupException | IllegalArgumentException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    @Override
    public synchronized CompletionStage<List<GroupInvitation>> invitations(UUID player, Instant now) {
        if (invites.values().removeIf(invite -> !invite.expiresAt().isAfter(now))) {
            revision++;
        }
        return completed(invites.values().stream().filter(invite -> invite.invitedId().equals(player))
                .map(invite -> new GroupInvitation(groups.get(invite.groupId()).group(),
                        invite.inviterId(), invite.expiresAt()))
                .sorted(Comparator.comparing(GroupInvitation::expiresAt)).toList());
    }

    @Override
    public synchronized CompletionStage<Void> declineInvite(UUID player, String groupName, Instant now) {
        StoredGroup stored = storedByName(groupName);
        if (stored == null || validInvite(player, stored.group().id(), now) == null) {
            return failed(GroupFailure.INVITE_MISSING_OR_EXPIRED, "No pending invitation.");
        }
        invites.remove(inviteId(player, stored.group().id()));
        revision++;
        return completed(null);
    }

    @Override
    public synchronized CompletionStage<Boolean> invitesEnabled(UUID player) {
        return completed(!invitesDisabled.contains(player));
    }

    @Override
    public synchronized CompletionStage<Map<String, Boolean>> preferences(UUID player) {
        return completed(preferences.getOrDefault(player, Map.of()));
    }

    @Override
    public synchronized CompletionStage<Void> setPreferences(UUID player, Map<String, Boolean> changes) {
        if (changes.keySet().stream().anyMatch(Friendship::relationship)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Use a two-player friendship action"));
        }
        preferences.put(player, Friendship.merge(preferences.getOrDefault(player, Map.of()), changes));
        revision++;
        return completed(null);
    }

    private boolean ignoredEitherWay(UUID actor, UUID other) {
        return ignores.getOrDefault(actor, Set.of()).contains(other) || ignores.getOrDefault(other, Set.of()).contains(actor);
    }

    @Override
    public synchronized CompletionStage<Set<UUID>> friendRequestTargets(UUID actor, Set<UUID> candidates) {
        return completed(Friendship.requestTargets(actor, candidates, preferences, other -> ignoredEitherWay(actor, other)));
    }

    @Override
    public synchronized CompletionStage<Friendship.Result> friendship(UUID actor, UUID other, Friendship action) {
        var mine = preferences.getOrDefault(actor, Map.of());
        var theirs = preferences.getOrDefault(other, Map.of());
        var result = action.check(actor, other, mine, theirs, ignoredEitherWay(actor, other));
        if (result == Friendship.Result.CHANGED) {
            preferences.put(actor, Friendship.merge(mine, action.changes(other, true)));
            preferences.put(other, Friendship.merge(theirs, action.changes(actor, false)));
            revision++;
        }
        return completed(result);
    }

    @Override
    public synchronized CompletionStage<Void> setInvitesEnabled(UUID player, boolean enabled) {
        if (enabled) {
            invitesDisabled.remove(player);
        } else {
            invitesDisabled.add(player);
        }
        revision++;
        return completed(null);
    }

    @Override
    public synchronized CompletionStage<Set<UUID>> bannedPlayers(UUID groupId) {
        return completed(Set.copyOf(bans.getOrDefault(groupId, Set.of())));
    }

    @Override
    public synchronized CompletionStage<Set<UUID>> groupInvitees(UUID groupId, Instant now) {
        invites.entrySet().removeIf(entry -> entry.getValue().groupId().equals(groupId)
                && !entry.getValue().expiresAt().isAfter(now));
        return completed(invites.values().stream()
                .filter(invite -> invite.groupId().equals(groupId))
                .map(Invite::invitedId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet()));
    }

    private boolean acceptsInvites(UUID actor, UUID target) {
        var prefs = preferences.getOrDefault(target, Map.of());
        return !invitesDisabled.contains(target) && !ignores.getOrDefault(target, Set.of()).contains(actor)
                && RequestAudience.read(prefs, "invites").allows(prefs, actor, () ->
                !java.util.Collections.disjoint(memberships.getOrDefault(actor, Map.of()).keySet(),
                        memberships.getOrDefault(target, Map.of()).keySet()));
    }

    @Override
    public synchronized CompletionStage<Set<UUID>> groupInviteTargets(UUID groupId, UUID actor, Set<UUID> candidates, Instant now) {
        if (!memberships.getOrDefault(actor, Map.of()).containsKey(groupId)) return completed(Set.of());
        var banned = bans.getOrDefault(groupId, Set.of());
        var eligible = new HashSet<UUID>();
        for (UUID target : candidates) {
            var groups = memberships.getOrDefault(target, Map.of());
            var pending = invites.get(inviteId(target, groupId));
            if (!groups.containsKey(groupId) && groups.size() < GroupAction.MAX_MEMBERSHIPS && !banned.contains(target)
                    && (pending == null || !pending.expiresAt().isAfter(now)) && acceptsInvites(actor, target)) {
                eligible.add(target);
            }
        }
        return completed(Set.copyOf(eligible));
    }

    @Override
    public synchronized CompletionStage<Void> invite(
            UUID groupId,
            UUID inviterId,
            UUID invitedId,
            Instant expiresAt,
            Instant requireNewAt
    ) {
        GroupMembership inviter = memberships.getOrDefault(inviterId, Map.of()).get(groupId);
        if (inviter == null || !inviter.group().id().equals(groupId)) {
            return failed(GroupFailure.NOT_MEMBER, "Inviter is not a member of that group");
        }
        if (!acceptsInvites(inviterId, invitedId)) {
            return failed(GroupFailure.INVITES_DISABLED, "That player is not accepting invitations.");
        }
        if (bans.getOrDefault(groupId, Set.of()).contains(invitedId)) {
            return failed(GroupFailure.BANNED, "That player is banned from this group.");
        }
        if (memberships.getOrDefault(invitedId, Map.of()).containsKey(groupId)) {
            return failed(GroupFailure.ALREADY_MEMBER, "That player is already in this group");
        }
        if (requireNewAt != null) {
            if (memberships.getOrDefault(invitedId, Map.of()).size() >= GroupAction.MAX_MEMBERSHIPS) {
                return failed(GroupFailure.MEMBER_LIMIT, "That player cannot join another group.");
            }
            if (validInvite(invitedId, groupId, requireNewAt) != null) {
                return failed(GroupFailure.INVALID_TARGET, "That player already has an invitation.");
            }
        }
        invites.put(inviteId(invitedId, groupId), new Invite(groupId, inviterId, invitedId, expiresAt));
        revision++;
        return completed(null);
    }

    @Override
    public synchronized CompletionStage<Group> acceptInvite(UUID invitedId, String groupName, Instant now) {
        StoredGroup stored = storedByName(groupName);
        if (stored == null) {
            return failed(GroupFailure.NOT_FOUND, "That group does not exist");
        }
        Invite invite = validInvite(invitedId, stored.group().id(), now);
        if (invite == null) {
            return failed(GroupFailure.INVITE_MISSING_OR_EXPIRED, "Invite is missing or expired");
        }
        return addMember(invitedId, stored, invite);
    }

    @Override
    public CompletionStage<Group> joinGroup(
            UUID playerId,
            String groupName,
            String password,
            boolean bypass,
            Instant now
    ) {
        StoredGroup stored;
        synchronized (this) {
            stored = storedByName(groupName);
            if (stored == null) {
                return failed(GroupFailure.NOT_FOUND, "That group does not exist");
            }
            if (memberships.getOrDefault(playerId, Map.of()).containsKey(stored.group().id())) {
                return failed(GroupFailure.ALREADY_MEMBER, "Player is already in this group");
            }
            Invite invite = validInvite(playerId, stored.group().id(), now);
            if (stored.group().visibility() == GroupVisibility.PUBLIC || bypass || invite != null) {
                return addMember(playerId, stored, invite);
            }
            if (stored.passwordHash() == null) {
                return failed(GroupFailure.INVITE_REQUIRED, "This private group requires an invitation");
            }
        }
        if (password != null && !passwords.allow(playerId, now)) {
            return failed(GroupFailure.PASSWORD_RATE_LIMITED, "Too many group password attempts. Try again in a minute.");
        }
        if (!GroupPasswords.matches(password, stored.passwordHash())) {
            return failed(GroupFailure.INVALID_PASSWORD, "The group password is incorrect");
        }
        synchronized (this) {
            // The owner may have disbanded and recreated the group while PBKDF2 was running.
            if (stored != storedByName(groupName)) {
                return failed(GroupFailure.NOT_FOUND, "That group does not exist");
            }
            return addMember(playerId, stored, validInvite(playerId, stored.group().id(), now));
        }
    }

    private CompletionStage<Group> addMember(UUID playerId, StoredGroup stored, Invite invite) {
        if (bans.getOrDefault(stored.group().id(), Set.of()).contains(playerId)) {
            return failed(GroupFailure.BANNED, "You are banned from this group.");
        }
        if (memberships.getOrDefault(playerId, Map.of()).containsKey(stored.group().id())) {
            return failed(GroupFailure.ALREADY_MEMBER, "Player is already in this group");
        }
        Group group = stored.group();
        try {
            GroupAction.checkCapacity(all(playerId), true, false);
        } catch (GroupException error) {
            return CompletableFuture.failedFuture(error);
        }
        putMember(new GroupMembership(group, playerId, GroupRole.MEMBER, hasSelection(playerId)));
        if (invite != null) {
            invites.remove(inviteId(playerId, group.id()));
        }
        revision++;
        return completed(group);
    }

    @Override
    public synchronized CompletionStage<GroupChange> manage(
            UUID actor, UUID groupId, GroupAction action, UUID target, String name) {
        StoredGroup stored = groups.get(groupId);
        if (stored == null) {
            return failed(GroupFailure.NOT_FOUND, "That group does not exist.");
        }
        Map<UUID, GroupRole> roles = roles(groupId);
        try {
            action.validate(stored.group(), roles, actor, target, name);
            if (action == GroupAction.TRANSFER) {
                GroupAction.checkCapacity(all(target), false, true);
            }
        } catch (GroupException error) {
            return CompletableFuture.failedFuture(error);
        }
        Group group = stored.group();
        boolean deleted = action == GroupAction.DISBAND;
        Set<UUID> affected = roles.keySet();
        if (action == GroupAction.REVOKE) {
            if (validInvite(target, groupId, Instant.now()) == null) {
                return failed(GroupFailure.INVITE_MISSING_OR_EXPIRED, "No pending invitation.");
            }
            invites.remove(inviteId(target, groupId));
            revision++;
            return completed(new GroupChange(group, Set.of(), false));
        }
        if (action == GroupAction.UNBAN) {
            if (!bans.containsKey(groupId) || !bans.get(groupId).remove(target)) {
                return failed(GroupFailure.INVALID_TARGET, "That player is not banned.");
            }
            revision++;
            return completed(new GroupChange(group, Set.of(), false));
        }
        if (deleted) {
            bans.remove(groupId);
            groups.remove(groupId);
            groupNames.remove(group.normalizedName());
            invites.values().removeIf(invite -> invite.groupId().equals(groupId));
        } else if (action == GroupAction.BAN) {
            bans.computeIfAbsent(groupId, ignored -> new HashSet<>()).add(target);
            invites.remove(inviteId(target, groupId));
            affected = roles.containsKey(target) ? Set.of(target) : Set.of();
        } else if (action == GroupAction.LEAVE || action == GroupAction.KICK) {
            affected = Set.of(action == GroupAction.LEAVE ? actor : target);
        } else {
            if (action == GroupAction.RENAME) {
                String normalized = GroupNames.normalize(name);
                if (groupNames.containsKey(normalized) && !normalized.equals(group.normalizedName())) {
                    return failed(GroupFailure.NAME_TAKEN, "A group with that name already exists.");
                }
                groupNames.remove(group.normalizedName());
                groupNames.put(normalized, groupId);
                group = new Group(groupId, name, normalized, group.ownerId(), group.visibility(), group.passwordProtected(), group.tag(), group.colour());
            } else if (action == GroupAction.TRANSFER) {
                group = new Group(groupId, group.name(), group.normalizedName(), target,
                        group.visibility(), group.passwordProtected(), group.tag(), group.colour());
            }
            if (group != stored.group()) {
                groups.put(groupId, new StoredGroup(group, stored.passwordHash()));
            } else {
                affected = Set.of(target);
            }
            for (UUID player : affected) {
                GroupMembership old = memberships.get(player).get(groupId);
                GroupRole role = action.roleAfter(player, actor, target, old.role());
                putMember(new GroupMembership(group, player, role, old.inactive()));
            }
            revision++;
            return completed(new GroupChange(group, affected, false));
        }
        for (UUID player : affected) {
            Map<UUID, GroupMembership> all = memberships.get(player);
            all.remove(groupId);
            if (all.isEmpty()) {
                memberships.remove(player);
            }
        }
        resetGroupChannel(affected, groupId);
        revision++;
        return completed(new GroupChange(group, affected, deleted));
    }

    private void resetGroupChannel(Set<UUID> players, UUID groupId) {
        String groupChannel = GroupChannels.id(groupId);
        players.forEach(playerId -> settings.computeIfPresent(playerId, (id, previous) ->
                previous.activeChannel().equals(groupChannel)
                        ? new PlayerSettings(id, defaultChannel, previous.directMessagesEnabled())
                        : previous));
    }

    @Override
    public CompletionStage<Boolean> isIgnoring(UUID ownerId, UUID ignoredId) {
        return completed(ignores.getOrDefault(ownerId, Set.of()).contains(ignoredId));
    }

    @Override
    public CompletionStage<Set<UUID>> ignoredPlayers(UUID ownerId) {
        return completed(Set.copyOf(ignores.getOrDefault(ownerId, Set.of())));
    }

    @Override
    public synchronized CompletionStage<Void> setIgnoring(UUID ownerId, UUID ignoredId, boolean ignored) {
        ignores.compute(ownerId, (id, existing) -> {
            Set<UUID> copy = ConcurrentHashMap.newKeySet();
            if (existing != null) {
                copy.addAll(existing);
            }
            if (ignored) {
                copy.add(ignoredId);
            } else {
                copy.remove(ignoredId);
            }
            return copy;
        });
        revision++;
        return completed(null);
    }

    private StoredGroup storedByName(String name) {
        UUID groupId = groupNames.get(GroupNames.normalize(name));
        return groupId == null ? null : groups.get(groupId);
    }

    private Invite validInvite(UUID playerId, UUID groupId, Instant now) {
        Invite invite = invites.get(inviteId(playerId, groupId));
        if (invite == null || !invite.expiresAt().isAfter(now)) {
            if (invite != null) {
                invites.remove(inviteId(playerId, groupId));
            }
            return null;
        }
        return invite;
    }

    private static String inviteId(UUID invitedId, UUID groupId) {
        return invitedId + ":" + groupId;
    }

    private static <T> CompletionStage<T> completed(T value) {
        return CompletableFuture.completedFuture(value);
    }

    private static <T> CompletionStage<T> failed(GroupFailure failure, String message) {
        return CompletableFuture.failedFuture(new GroupException(failure, message));
    }
}
