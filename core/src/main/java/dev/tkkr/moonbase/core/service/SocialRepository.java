package dev.tkkr.moonbase.core.service;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupChange;
import dev.tkkr.moonbase.core.model.GroupInvitation;
import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.model.GroupRole;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.model.PlayerSettings;
import dev.tkkr.moonbase.core.model.PlayerSocialState;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public interface SocialRepository extends AutoCloseable {
    void setDefaultChannel(String defaultChannel);

    CompletionStage<PlayerSettings> settings(UUID playerId, String defaultChannel);

    default CompletionStage<PlayerSocialState> loadPlayerState(
            UUID playerId,
            String defaultChannel
    ) {
        CompletionStage<PlayerSettings> settingsStage = settings(playerId, defaultChannel);
        CompletionStage<List<GroupMembership>> membershipStage = memberships(playerId);
        CompletionStage<Set<UUID>> ignoredStage = ignoredPlayers(playerId);
        CompletionStage<Set<UUID>> membersStage = membershipStage.thenCompose(all -> all.stream()
                .filter(m -> !m.inactive()).findFirst()
                .map(m -> groupMembers(m.group().id()))
                .orElseGet(() -> CompletableFuture.completedFuture(Set.of())));
        return settingsStage.thenCombine(membershipStage, StateParts::new)
                .thenCombine(ignoredStage,
                        (parts, ignored) -> new StateParts(
                                parts.settings(), parts.memberships(), ignored))
                .thenCombine(membersStage,
                        (parts, members) -> new PlayerSocialState(
                                parts.settings(), parts.memberships(), parts.ignored(), members));
    }

    default CompletionStage<PlayerSocialState> loadPlayerState(
            UUID playerId,
            String username,
            String defaultChannel
    ) {
        return recordPlayerName(playerId, username)
                .thenCompose(ignored -> loadPlayerState(playerId, defaultChannel));
    }

    CompletionStage<Void> recordPlayerName(UUID playerId, String username);

    CompletionStage<Map<UUID, String>> playerNames(Set<UUID> playerIds);

    CompletionStage<Void> setActiveChannel(UUID playerId, String channelId);

    default CompletionStage<Void> setActiveGroupChannel(UUID playerId, UUID groupId) {
        return selectGroup(playerId, groupId, true);
    }

    CompletionStage<Void> selectGroup(UUID playerId, UUID groupId, boolean changeChannel);

    CompletionStage<Boolean> compareAndSetActiveChannel(
            UUID playerId,
            String expectedChannelId,
            String channelId
    );

    CompletionStage<Void> setDirectMessagesEnabled(UUID playerId, boolean enabled);

    CompletionStage<Group> createGroup(
            UUID ownerId,
            String name,
            GroupVisibility visibility,
            String password
    );

    CompletionStage<Optional<Group>> groupByName(String name);

    CompletionStage<List<Group>> listGroups(boolean includePrivate);

    CompletionStage<List<GroupMembership>> memberships(UUID playerId);

    default CompletionStage<Optional<GroupMembership>> groupForMember(UUID playerId) {
        return memberships(playerId).thenApply(all -> all.stream().filter(m -> !m.inactive()).findFirst());
    }

    CompletionStage<Map<UUID, GroupRole>> groupRoles(UUID groupId);

    CompletionStage<Set<UUID>> groupMembers(UUID groupId);

    /** All groups count for request audiences, including inactive memberships. */
    default CompletionStage<Set<UUID>> sharedGroupPlayers(UUID player) {
        return memberships(player).thenCompose(all -> {
            var members = all.stream().map(m -> groupMembers(m.group().id()).toCompletableFuture()).toList();
            return CompletableFuture.allOf(members.toArray(CompletableFuture[]::new)).thenApply(unused ->
                    members.stream().map(CompletableFuture::join).filter(ids -> ids.contains(player))
                            .flatMap(Set::stream).collect(java.util.stream.Collectors.toUnmodifiableSet()));
        });
    }

    CompletionStage<Set<UUID>> groupInvitees(UUID groupId, Instant now);

    CompletionStage<Optional<UUID>> knownPlayer(String username);

    default CompletionStage<GroupChange> changePrivacy(UUID actor, UUID groupId, GroupPrivacy privacy) {
        return updateGroup(actor, groupId, privacy);
    }

    CompletionStage<GroupChange> updateGroup(UUID actor, UUID groupId, GroupUpdate change);

    CompletionStage<List<GroupInvitation>> invitations(UUID player, Instant now);

    CompletionStage<Void> declineInvite(UUID player, String groupName, Instant now);

    default CompletionStage<Boolean> friends(UUID player, UUID other) {
        return preferences(player).thenApply(values -> values.getOrDefault(RequestAudience.friend(other), false));
    }

    /** Check a picker snapshot in bulk. The final request is validated again under the friendship lock. */
    CompletionStage<Set<UUID>> friendRequestTargets(UUID actor, Set<UUID> candidates);

    CompletionStage<Friendship.Result> friendship(UUID actor, UUID other, Friendship action);

    CompletionStage<Boolean> invitesEnabled(UUID player);

    CompletionStage<Map<String, Boolean>> preferences(UUID player);

    default CompletionStage<Void> setPreference(UUID player, String key, boolean enabled) {
        return setPreferences(player, Map.of(key, enabled));
    }

    /** Replace related flags together, so a partially updated audience can never allow everyone. */
    CompletionStage<Void> setPreferences(UUID player, Map<String, Boolean> changes);

    CompletionStage<Void> setInvitesEnabled(UUID player, boolean enabled);

    CompletionStage<Set<UUID>> bannedPlayers(UUID groupId);

    /** Eligible online candidates for one group, including audiences shared through inactive memberships. */
    CompletionStage<Set<UUID>> groupInviteTargets(UUID groupId, UUID actor, Set<UUID> candidates, Instant now);

    /** Named commands may renew an invitation. A picker click must still be a new invitation when it commits. */
    default CompletionStage<Void> invite(UUID groupId, UUID inviterId, UUID invitedId, Instant expiresAt) {
        return invite(groupId, inviterId, invitedId, expiresAt, null);
    }

    CompletionStage<Void> invite(UUID groupId, UUID inviterId, UUID invitedId, Instant expiresAt, Instant requireNewAt);

    CompletionStage<Group> acceptInvite(UUID invitedId, String groupName, Instant now);

    CompletionStage<Group> joinGroup(
            UUID playerId,
            String groupName,
            String password,
            boolean bypass,
            Instant now
    );

    CompletionStage<GroupChange> manage(UUID actor, UUID groupId, GroupAction action, UUID target, String name);

    CompletionStage<Boolean> isIgnoring(UUID ownerId, UUID ignoredId);

    CompletionStage<Set<UUID>> ignoredPlayers(UUID ownerId);

    CompletionStage<Void> setIgnoring(UUID ownerId, UUID ignoredId, boolean ignored);

    @Override
    default void close() {
    }

    record StateParts(
            PlayerSettings settings,
            List<GroupMembership> memberships,
            Set<UUID> ignored
    ) {
        StateParts(PlayerSettings settings, List<GroupMembership> memberships) {
            this(settings, memberships, Set.of());
        }
    }
}
