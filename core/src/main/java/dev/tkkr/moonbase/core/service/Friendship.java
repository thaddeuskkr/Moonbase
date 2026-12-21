package dev.tkkr.moonbase.core.service;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** A friendship or pending request has two matching entries, changed under the same lock or transaction. */
public enum Friendship {
    REQUEST, ACCEPT, DECLINE, CANCEL, REMOVE, FORGET;

    public static final String REQUESTS = "friendrequests";
    public static final String REQUEST_ALERTS = "friendrequestalerts";
    public static final String ACCEPT_ALERTS = "friendacceptalerts";

    public static final String JOIN_ALERTS = "friendjoinalerts";
    public static final String LEAVE_ALERTS = "friendleavealerts";

    public enum Result { CHANGED, UNAVAILABLE, FULL, PENDING, ALREADY_FRIENDS }

    public enum ListKind {
        FRIENDS("friend-"), RECEIVED("request-in-"), SENT("request-out-"), PREVIOUS("prior-");

        private final String prefix;

        ListKind(String prefix) { this.prefix = prefix; }

        public String key(UUID player) { return prefix + player; }

        public Set<UUID> players(Map<String, Boolean> preferences) {
            return preferences.entrySet().stream().filter(e -> e.getValue() && e.getKey().startsWith(prefix))
                    .map(e -> UUID.fromString(e.getKey().substring(prefix.length()))).collect(Collectors.toUnmodifiableSet());
        }

        public int count(Map<String, Boolean> preferences) {
            int count = 0;
            for (var entry : preferences.entrySet()) {
                if (entry.getValue() && entry.getKey().startsWith(prefix)) count++;
            }
            return count;
        }

        public boolean contains(Map<String, Boolean> values, UUID player) {
            return values.getOrDefault(key(player), false);
        }
    }

    public static boolean relationship(String key) {
        for (var kind : ListKind.values()) if (key.startsWith(kind.prefix)) return true;
        return false;
    }

    public static Set<UUID> requestTargets(UUID actor, Set<UUID> candidates, Map<UUID, Map<String, Boolean>> preferences,
                                           java.util.function.Predicate<UUID> ignored) {
        var mine = preferences.getOrDefault(actor, Map.of());
        return candidates.stream().filter(other -> REQUEST.check(actor, other, mine,
                preferences.getOrDefault(other, Map.of()), ignored.test(other)) == Result.CHANGED)
                .collect(Collectors.toUnmodifiableSet());
    }

    public Result check(UUID actor, UUID other, Map<String, Boolean> mine, Map<String, Boolean> theirs, boolean ignored) {
        if (actor.equals(other)) return Result.UNAVAILABLE;
        boolean friends = ListKind.FRIENDS.contains(mine, other) && ListKind.FRIENDS.contains(theirs, actor);
        boolean incoming = ListKind.RECEIVED.contains(mine, other) && ListKind.SENT.contains(theirs, actor);
        boolean outgoing = ListKind.SENT.contains(mine, other) && ListKind.RECEIVED.contains(theirs, actor);
        if (this == REQUEST || this == ACCEPT) {
            if (ignored || (this == REQUEST && !theirs.getOrDefault(REQUESTS, true))) return Result.UNAVAILABLE;
            if (friends) return Result.ALREADY_FRIENDS;
            if (this == REQUEST && (incoming || outgoing)) return Result.PENDING;
            if (this == ACCEPT && !incoming) return Result.UNAVAILABLE;
            if (ListKind.FRIENDS.count(mine) >= RequestAudience.MAX_FRIENDS
                    || ListKind.FRIENDS.count(theirs) >= RequestAudience.MAX_FRIENDS
                    || this == REQUEST && (ListKind.SENT.count(mine) >= RequestAudience.MAX_FRIENDS
                    || ListKind.RECEIVED.count(theirs) >= RequestAudience.MAX_FRIENDS)) return Result.FULL;
        } else if (this == DECLINE && !incoming || this == CANCEL && !outgoing || this == REMOVE && !friends
                || this == FORGET && !ListKind.PREVIOUS.contains(mine, other)) {
            return Result.UNAVAILABLE;
        }
        return Result.CHANGED;
    }

    public Map<String, Boolean> changes(UUID other, boolean actor) {
        if (this == FORGET) return actor ? Map.of(ListKind.PREVIOUS.key(other), false) : Map.of();
        if (this == REMOVE) return Map.of(ListKind.FRIENDS.key(other), false);
        boolean sending = (this == REQUEST || this == CANCEL) == actor;
        String pending = (sending ? ListKind.SENT : ListKind.RECEIVED).key(other);
        if (this == ACCEPT) return Map.of(pending, false, ListKind.FRIENDS.key(other), true, ListKind.PREVIOUS.key(other), false);
        return Map.of(pending, this == REQUEST);
    }

    public static Map<String, Boolean> merge(Map<String, Boolean> current, Map<String, Boolean> changes) {
        var next = new HashMap<>(current);
        changes.forEach((key, value) -> {
            if (!value && relationship(key)) next.remove(key);
            else next.put(key, value);
        });
        return Map.copyOf(next);
    }
}
