package dev.tkkr.moonbase.core.model;

import java.util.Objects;
import java.util.UUID;

public record GroupMembership(Group group, UUID memberId, GroupRole role, boolean inactive) {
    // Old snapshots have one membership per player and omit inactive.
    public GroupMembership(Group group, UUID memberId, GroupRole role) {
        this(group, memberId, role, false);
    }

    public GroupMembership {
        group = Objects.requireNonNull(group, "group");
        memberId = Objects.requireNonNull(memberId, "memberId");
        role = Objects.requireNonNull(role, "role");
    }
}
