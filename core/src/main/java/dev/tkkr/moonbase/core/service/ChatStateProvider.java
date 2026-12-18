package dev.tkkr.moonbase.core.service;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.PlayerSettings;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/** Supplies the small piece of social state required while routing a chat message. */
public interface ChatStateProvider {
    record DirectState(PlayerSettings settings, boolean ignoringSender) {
        public DirectState withAudience(boolean allowed) {
            return allowed ? this : new DirectState(new PlayerSettings(settings.playerId(), settings.activeChannel(), false),
                    ignoringSender);
        }
    }

    record GroupState(Group group, Set<UUID> members) {
        public GroupState {
            members = Set.copyOf(members);
        }
    }

    /** Whether this player's complete online state is safe to use for sending chat. */
    default boolean ready(UUID playerId) {
        return true;
    }

    CompletionStage<DirectState> directState(
            UUID recipientId,
            UUID senderId,
            String defaultChannel
    );

    default CompletionStage<Optional<Group>> publicGroup(UUID playerId) {
        return java.util.concurrent.CompletableFuture.completedFuture(group(playerId));
    }

    default Optional<Group> group(UUID playerId) {
        return Optional.empty();
    }

    CompletionStage<Optional<GroupState>> groupState(UUID playerId);

    default CompletionStage<Optional<GroupState>> groupState(UUID playerId, UUID groupId) {
        return groupState(playerId).thenApply(state -> state.filter(s -> s.group().id().equals(groupId)));
    }
}
