package dev.tkkr.moonbase.core.model;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public record PlayerSocialState(
        PlayerSettings settings,
        List<GroupMembership> memberships,
        Set<UUID> ignoredPlayers,
        Set<UUID> groupMembers
) {
    public Optional<GroupMembership> groupMembership() {
        return memberships.stream().filter(m -> !m.inactive()).findFirst();
    }

    public PlayerSocialState {
        settings = Objects.requireNonNull(settings, "settings");
        memberships = List.copyOf(memberships);
        ignoredPlayers = Set.copyOf(ignoredPlayers);
        groupMembers = Set.copyOf(groupMembers);
    }
}
