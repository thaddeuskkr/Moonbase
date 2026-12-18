package dev.tkkr.moonbase.utility;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.UUID;

/** Native text objects render inline in buttons, headings and plain messages. */
record DialogIcon(String sprite, UUID player) {
    static DialogIcon head(UUID id) {
        return new DialogIcon(null, id);
    }

    static DialogIcon item(String sprite) {
        return new DialogIcon(sprite, null);
    }

    // Bind art to stable identifiers, independent of the operator's section order and wording.
    static DialogIcon section(String key) {
        return item(switch (key) {
            case "settings" -> "comparator";
            case "homes" -> "oak_door";
            case "stats" -> "writable_book";
            case "leaders" -> "golden_helmet";
            case "teleport" -> "ender_pearl";
            case "friends" -> "totem_of_undying";
            case "groups" -> "name_tag";
            case "chat" -> "oak_sign";
            case "sending" -> "feather";
            case "gameplay" -> "diamond_pickaxe";
            default -> throw new IllegalArgumentException("Unknown menu section " + key);
        });
    }

    JsonObject before(JsonObject label) {
        var icon = new JsonObject();
        icon.addProperty("type", "object");
        if (player == null) {
            icon.addProperty("object", "atlas");
            icon.addProperty("atlas", "minecraft:items");
            icon.addProperty("sprite", "minecraft:item/" + sprite);
        } else {
            // An ID-only profile lets Minecraft resolve the skin independently of the display name.
            icon.addProperty("object", "player");
            var id = new JsonArray(4);
            id.add((int) (player.getMostSignificantBits() >>> 32));
            id.add((int) player.getMostSignificantBits());
            id.add((int) (player.getLeastSignificantBits() >>> 32));
            id.add((int) player.getLeastSignificantBits());
            var profile = new JsonObject();
            profile.add("id", id);
            icon.add("player", profile);
        }
        var extra = new JsonArray();
        var space = new JsonObject();
        space.addProperty("text", " ");
        extra.add(space);
        extra.add(label);
        icon.add("extra", extra);
        return icon;
    }
}
