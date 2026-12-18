package dev.tkkr.moonbase.core.service;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupFailure;

import java.util.Locale;
import java.util.UUID;

/** Apply only the edited field to the current group under the repository lock. */
public sealed interface GroupUpdate permits GroupPrivacy, GroupUpdate.Appearance {
    Group apply(Group group, UUID actor);

    default String passwordHash(String current) {
        return current;
    }

    record Appearance(boolean tag, String value) implements GroupUpdate {
        public Appearance {
            Group.validateStyle(tag ? value : "", tag ? "" : value);
        }

        public static Appearance parse(String[] args) {
            boolean tag = args[0].equalsIgnoreCase("tag");
            if (args.length != 2) {
                throw new IllegalArgumentException("Supply a value or off.");
            }
            String value = args[1].equalsIgnoreCase("off") ? "" : args[1];
            return new Appearance(tag, tag ? value : value.toLowerCase(Locale.ROOT));
        }

        @Override
        public Group apply(Group group, UUID actor) {
            if (!actor.equals(group.ownerId())) {
                throw new GroupException(GroupFailure.NOT_OWNER, "Only the owner can change group appearance.");
            }
            return new Group(group.id(), group.name(), group.normalizedName(), actor, group.visibility(),
                    group.passwordProtected(), tag ? value : group.tag(), tag ? group.colour() : value);
        }
    }
}
