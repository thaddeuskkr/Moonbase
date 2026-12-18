package dev.tkkr.moonbase.core.model;

import java.util.Objects;
import java.util.UUID;

public record Group(
        UUID id,
        String name,
        String normalizedName,
        UUID ownerId,
        GroupVisibility visibility,
        boolean passwordProtected,
        String tag,
        String colour
) {
    public static final java.util.List<String> COLOURS = java.util.List.of("red", "gold", "yellow", "green",
            "aqua", "blue", "light_purple", "white", "gray", "dark_green", "dark_aqua", "dark_purple");

    public Group(UUID id, String name, String normalizedName, UUID ownerId, GroupVisibility visibility,
                 boolean passwordProtected) {
        this(id, name, normalizedName, ownerId, visibility, passwordProtected, "", "");
    }

    public String label() {
        return tag.isEmpty() ? name : tag + " · " + name;
    }

    public String styled(String placeholder) {
        return colour.isEmpty() ? placeholder : "<" + colour + ">" + placeholder + "</" + colour + ">";
    }

    public static void validateStyle(String tag, String colour) {
        if (!tag.matches("[A-Za-z0-9_]{0,6}") || (!colour.isEmpty() && !COLOURS.contains(colour))) {
            throw new IllegalArgumentException("Invalid group tag or colour.");
        }
    }

    public Group {
        tag = Objects.requireNonNullElse(tag, "");
        colour = Objects.requireNonNullElse(colour, "");
        validateStyle(tag, colour);
        id = Objects.requireNonNull(id, "id");
        name = Objects.requireNonNull(name, "name");
        normalizedName = Objects.requireNonNull(normalizedName, "normalizedName");
        ownerId = Objects.requireNonNull(ownerId, "ownerId");
        visibility = Objects.requireNonNull(visibility, "visibility");
    }
}
