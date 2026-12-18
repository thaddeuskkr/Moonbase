package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.model.GroupRole;

import java.util.Locale;
import java.util.UUID;

/** Membership and role are resolved at the authority. Only the backend owns the position. */
public record GroupHome(UUID group, boolean manager, String command, String name) {
    public GroupHome {
        if (!command.matches("homes|home|sethome|delhome") || !name.matches("[a-zA-Z0-9_-]{1,32}")
                || (command.equals("homes") && !name.matches("[1-9][0-9]{0,7}"))) {
            throw new IllegalArgumentException("Invalid group home request");
        }
    }

    public static GroupHome of(GroupMembership membership, String[] args) {
        String command = args[0].toLowerCase(Locale.ROOT);
        // A confirmation for a previous selection cannot send the player to another group's home.
        boolean confirmed = command.equals("home") && args.length == 3
                && args[2].equals("!confirm-" + membership.group().id());
        if (args.length > 2 && !confirmed) {
            throw new IllegalArgumentException("Unexpected arguments");
        }
        return new GroupHome(membership.group().id(), membership.role() != GroupRole.MEMBER, command,
                args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : command.equals("homes") ? "1" : "home");
    }

    public TravelDialogs.Confirmation confirmation() {
        return new TravelDialogs.Confirmation("Teleport to group home " + name + "?",
                "/moonbase:group home " + name + " !confirm-" + group);
    }

    public String encode() {
        return group + " " + manager + " " + command + " " + name;
    }

    static GroupHome decode(String value) {
        String[] fields = value.split(" ", -1);
        if (fields.length != 4) {
            throw new IllegalArgumentException("Malformed group home request");
        }
        return new GroupHome(UUID.fromString(fields[0]), Boolean.parseBoolean(fields[1]), fields[2], fields[3]);
    }
}
