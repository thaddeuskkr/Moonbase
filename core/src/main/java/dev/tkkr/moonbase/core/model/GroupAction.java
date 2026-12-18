package dev.tkkr.moonbase.core.model;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Evaluated inside the repository's write lock or transaction, never from a command cache. */
public enum GroupAction {
    BAN, UNBAN, REVOKE, KICK, PROMOTE, DEMOTE, TRANSFER, RENAME, LEAVE, DISBAND;

    public static final int MAX_MEMBERSHIPS = 10;
    public static final int MAX_OWNED = 3;

    public static void checkCapacity(List<GroupMembership> memberships, boolean joining, boolean owning) {
        if (joining && memberships.size() >= MAX_MEMBERSHIPS) {
            throw new GroupException(GroupFailure.MEMBER_LIMIT, "You can belong to at most 10 groups.");
        }
        if (owning && memberships.stream().filter(m -> m.role() == GroupRole.OWNER).count() >= MAX_OWNED) {
            throw new GroupException(GroupFailure.OWNER_LIMIT, "A player can own at most 3 groups.");
        }
    }

    public boolean needsConfirmation(Group group, String[] args) {
        return this == DISBAND && (args.length != 2 || !args[1].equalsIgnoreCase(group.name()));
    }

    public boolean validArguments(String[] args) {
        return args.length == (this == LEAVE ? 1 : 2);
    }

    public boolean permitted(GroupRole role) {
        return role == GroupRole.OWNER || role == GroupRole.MANAGER && (this == KICK || this == REVOKE);
    }

    public boolean eligible(GroupRole actor, GroupRole other) {
        return other != null && other != GroupRole.OWNER
                && (actor != GroupRole.MANAGER || other == GroupRole.MEMBER)
                && (this != PROMOTE || other == GroupRole.MEMBER)
                && (this != DEMOTE || other == GroupRole.MANAGER);
    }

    public void validate(Group group, Map<UUID, GroupRole> roles, UUID actor, UUID target, String name) {
        GroupRole role = roles.get(actor);
        if (role == null) {
            throw new GroupException(GroupFailure.NOT_MEMBER, "You are not in this group.");
        }
        if (this == LEAVE) {
            if (role == GroupRole.OWNER) {
                throw new GroupException(GroupFailure.OWNER_LEAVE, "Transfer ownership or use /group disband.");
            }
            return;
        }
        if (!permitted(role)) {
            throw new GroupException(GroupFailure.NOT_AUTHORIZED, "Your group role cannot do that.");
        }
        if (this == DISBAND && !group.name().equalsIgnoreCase(name)) {
            throw new GroupException(GroupFailure.NOT_FOUND, "The group name has changed.");
        }
        if (this == DISBAND || this == RENAME || this == REVOKE || this == UNBAN) {
            return;
        }
        GroupRole other = roles.get(target);
        if (this == BAN && other == null) {
            return;
        }
        if (actor.equals(target) || !eligible(role, other)) {
            throw new GroupException(GroupFailure.INVALID_TARGET, "Choose an eligible member of this group.");
        }
    }

    public GroupRole roleAfter(UUID player, UUID actor, UUID target, GroupRole previous) {
        if (this == TRANSFER && player.equals(actor)) {
            return GroupRole.MEMBER;
        }
        return this != RENAME && player.equals(target) ? newRole() : previous;
    }

    public GroupRole newRole() {
        return switch (this) {
            case PROMOTE -> GroupRole.MANAGER;
            case DEMOTE -> GroupRole.MEMBER;
            case TRANSFER -> GroupRole.OWNER;
            default -> throw new IllegalStateException("No role change for " + this);
        };
    }
}
