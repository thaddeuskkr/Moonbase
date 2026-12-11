package dev.tkkr.moonbase.velocity.link;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which servers players may teleport between, from {@code utilities.teleport.cross-server}. Server names are matched
 * without regard to case, as Velocity does. Teleports within one server are never limited here.
 *
 * @param enabled             allows teleports between servers at all
 * @param noOutgoing          servers players cannot teleport out of
 * @param noIncoming          servers that refuse players teleporting in from another server
 * @param groups              each grouped server's group; a grouped server only exchanges players within its group,
 *                            and servers in no group only with other servers in no group
 * @param checkCompatibility  refuses teleports to servers whose game version or required mods the player's client
 *                            may not have
 */
public record CrossServerRules(boolean enabled, Set<String> noOutgoing, Set<String> noIncoming,
                               Map<String, String> groups, boolean checkCompatibility) {
    public static final CrossServerRules DEFAULTS = new CrossServerRules(true, Set.of(), Set.of(), Map.of(), true);

    /** Why a rule refuses a teleport, each with its own message. */
    public enum Refusal {
        DISABLED, OUTGOING, INCOMING, GROUP
    }

    public CrossServerRules {
        noOutgoing = names(noOutgoing, "no-outgoing");
        noIncoming = names(noIncoming, "no-incoming");
        groups = Map.copyOf(Objects.requireNonNull(groups, "groups"));
    }

    /**
     * Builds the rules from {@code groups} given as group name to its servers. Rejects a server listed in two
     * groups, since it could not tell which group it belongs to.
     */
    public static CrossServerRules of(boolean enabled, List<String> noOutgoing, List<String> noIncoming,
                                      Map<String, List<String>> groups, boolean checkCompatibility) {
        Objects.requireNonNull(noOutgoing, "cross-server.no-outgoing must be a list");
        Objects.requireNonNull(noIncoming, "cross-server.no-incoming must be a list");
        Objects.requireNonNull(groups, "cross-server.groups must be a mapping");
        Map<String, String> membership = new HashMap<>();
        groups.forEach((group, servers) -> {
            if (group == null || group.isBlank() || servers == null) {
                throw new IllegalArgumentException("cross-server.groups entries must name a list of servers");
            }
            for (String server : servers) {
                String name = name(server, "groups." + group);
                String previous = membership.putIfAbsent(name, group.strip().toLowerCase(Locale.ROOT));
                if (previous != null) {
                    throw new IllegalArgumentException("cross-server.groups lists " + server
                            + " in more than one group");
                }
            }
        });
        return new CrossServerRules(enabled, Set.copyOf(noOutgoing), Set.copyOf(noIncoming), membership,
                checkCompatibility);
    }

    /** Returns why a teleport from {@code origin} to {@code destination} is refused, or null when it is allowed. */
    public Refusal check(String origin, String destination) {
        String from = origin.toLowerCase(Locale.ROOT);
        String to = destination.toLowerCase(Locale.ROOT);
        if (from.equals(to)) {
            return null;
        }
        if (!enabled) {
            return Refusal.DISABLED;
        }
        if (noOutgoing.contains(from)) {
            return Refusal.OUTGOING;
        }
        if (noIncoming.contains(to)) {
            return Refusal.INCOMING;
        }
        return Objects.equals(groups.get(from), groups.get(to)) ? null : Refusal.GROUP;
    }

    private static Set<String> names(Set<String> values, String setting) {
        return Objects.requireNonNull(values, setting).stream().map(value -> name(value, setting))
                .collect(Collectors.toUnmodifiableSet());
    }

    private static String name(String value, String setting) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("cross-server." + setting + " cannot contain blank server names");
        }
        return value.strip().toLowerCase(Locale.ROOT);
    }
}
