package dev.tkkr.moonbase.core.model;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record GroupChange(Group group, Set<UUID> affectedMembers, boolean deleted) {
    public GroupChange {
        group = Objects.requireNonNull(group, "group");
        affectedMembers = Set.copyOf(affectedMembers);
    }
}
