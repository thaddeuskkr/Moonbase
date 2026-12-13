package dev.tkkr.moonbase.velocity.integration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Combines the contexts LuckPerms calculates for a player with the contexts Moonbase checks permissions in. */
final class PermissionContexts {
    /** The LuckPerms context key Moonbase fills with the name of the backend a player is on. */
    static final String SERVER = "server";

    private PermissionContexts() {
    }

    /**
     * Returns the calculated contexts without their {@code server} values and without any key a backend context
     * replaces, followed by {@code server=serverId} and every backend context. Values for one key may repeat, as in
     * a LuckPerms context set.
     */
    static List<Map.Entry<String, String>> merge(
            Iterable<Map.Entry<String, String>> calculated,
            String serverId,
            Map<String, String> backendContexts
    ) {
        List<Map.Entry<String, String>> merged = new ArrayList<>();
        for (Map.Entry<String, String> context : calculated) {
            String key = context.getKey();
            if (!key.equals(SERVER) && !backendContexts.containsKey(key)) {
                merged.add(Map.entry(key, context.getValue()));
            }
        }
        merged.add(Map.entry(SERVER, serverId));
        backendContexts.forEach((key, value) -> merged.add(Map.entry(key, value)));
        return merged;
    }
}
