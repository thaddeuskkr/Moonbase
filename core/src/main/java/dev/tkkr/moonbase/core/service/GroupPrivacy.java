package dev.tkkr.moonbase.core.service;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupFailure;
import dev.tkkr.moonbase.core.model.GroupVisibility;

import java.util.Locale;
import java.util.UUID;

/** A privacy change contains only a derived hash. Listing changes preserve the current hash. */
public final class GroupPrivacy implements GroupUpdate {
    private final GroupVisibility mode;
    private final String hash;

    private GroupPrivacy(GroupVisibility mode, String hash) {
        this.mode = mode;
        this.hash = hash;
    }

    public static GroupPrivacy parse(String[] args) {
        if (args.length == 2) {
            String value = args[1].toLowerCase(Locale.ROOT);
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "password" -> { return password(args[1]); }
                case "privacy" -> {
                    if (value.equals("public")) {
                        return new GroupPrivacy(GroupVisibility.PUBLIC, null);
                    }
                    if (value.equals("invite-only")) {
                        return new GroupPrivacy(GroupVisibility.INVITE_ONLY, null);
                    }
                }
                case "listing" -> {
                    if (value.equals("on") || value.equals("off")) {
                        return new GroupPrivacy(value.equals("on") ? GroupVisibility.LISTED_PASSWORD
                                : GroupVisibility.PRIVATE, null);
                    }
                }
            }
        } else if (args.length == 3 && args[0].equalsIgnoreCase("privacy") && args[1].equalsIgnoreCase("password")) {
            return password(args[2]);
        }
        throw new IllegalArgumentException("Use /group privacy public|invite-only|password <password>, "
                + "/group password <password> or /group listing on|off.");
    }

    private static GroupPrivacy password(String password) {
        return new GroupPrivacy(GroupVisibility.PRIVATE, GroupPasswords.hash(password));
    }

    public Group apply(Group group, UUID actor) {
        if (!group.ownerId().equals(actor)) {
            throw new GroupException(GroupFailure.NOT_OWNER, "Only the owner can change group privacy.");
        }
        if (mode.requiresPassword() && hash == null && !group.passwordProtected()) {
            throw new GroupException(GroupFailure.PASSWORD_REQUIRED, "Set a password before changing the listing.");
        }
        GroupVisibility next = hash != null && group.passwordProtected() ? group.visibility() : mode;
        return new Group(group.id(), group.name(), group.normalizedName(), actor, next, next.requiresPassword(),
                group.tag(), group.colour());
    }

    public String passwordHash(String current) {
        return mode.requiresPassword() && hash == null ? current : hash;
    }
}
