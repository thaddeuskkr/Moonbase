package dev.tkkr.moonbase.core.service;

import dev.tkkr.moonbase.core.model.GroupMembership;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;

/** A recipient's allow list never grants automatic teleportation or overrides a disabled feature. */
public enum RequestAudience {
    ANYONE("anyone", "Anyone"), FRIENDS("friends", "Friends"), GROUP("group", "Group"),
    BOTH("both", "Friends or Group"), OFF("off", "OFF");

    public static final int MAX_FRIENDS = 100;
    public final String id;
    public final String label;

    RequestAudience(String id, String label) {
        this.id = id;
        this.label = label;
    }

    public RequestAudience next() {
        return switch (this) {
            case ANYONE -> FRIENDS;
            case FRIENDS -> GROUP;
            case GROUP -> BOTH;
            case BOTH -> OFF;
            case OFF -> ANYONE;
        };
    }

    public static boolean supports(String key) {
        return switch (key) {
            case "visits", "summons", "dmtoggle", "invites" -> true;
            default -> false;
        };
    }

    public static RequestAudience parse(String id) {
        for (var audience : values()) if (audience.id.equals(id)) return audience;
        return null;
    }

    public static String friend(UUID player) {
        return Friendship.ListKind.FRIENDS.key(player);
    }

    public static Set<UUID> friends(Map<String, Boolean> prefs) {
        return Friendship.ListKind.FRIENDS.players(prefs);
    }

    /** OFF lives in the existing master flag. Turning it back on via chat restores the last filter. */
    public static RequestAudience read(Map<String, Boolean> prefs, String key) {
        boolean friends = prefs.getOrDefault(key + "-friends", false);
        boolean group = prefs.getOrDefault(key + "-group", false);
        return friends ? group ? BOTH : FRIENDS : group ? GROUP : ANYONE;
    }

    public Map<String, Boolean> flags(String key) {
        if (!supports(key) || this == OFF) throw new IllegalArgumentException("Invalid audience");
        return Map.of(key + "-friends", this == FRIENDS || this == BOTH, key + "-group", this == GROUP || this == BOTH);
    }

    public boolean allows(Map<String, Boolean> prefs, UUID sender, BooleanSupplier sharedGroup) {
        return switch (this) {
            case ANYONE -> true;
            case FRIENDS -> prefs.getOrDefault(friend(sender), false);
            case GROUP -> sharedGroup.getAsBoolean();
            case BOTH -> prefs.getOrDefault(friend(sender), false) || sharedGroup.getAsBoolean();
            case OFF -> false;
        };
    }

    public static boolean shared(List<GroupMembership> a, List<GroupMembership> b) {
        return a.stream().anyMatch(left -> b.stream().anyMatch(right -> left.group().id().equals(right.group().id())));
    }

    public static CompletionStage<Boolean> accepts(SocialRepository repository, UUID recipient, UUID sender, String key) {
        return repository.preferences(recipient).thenCompose(prefs -> {
            var mode = read(prefs, key);
            if (mode.allows(prefs, sender, () -> false)) return CompletableFuture.completedFuture(true);
            if (mode == FRIENDS) return CompletableFuture.completedFuture(false);
            return repository.memberships(recipient).thenCombine(repository.memberships(sender), RequestAudience::shared);
        });
    }
}
