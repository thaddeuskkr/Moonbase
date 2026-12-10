package dev.tkkr.apolune.utility;

import java.util.Map;
import java.util.Set;

public final class ChatCommandNames {
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("ch", "channel"), Map.entry("msg", "message"), Map.entry("tell", "message"),
            Map.entry("w", "message"), Map.entry("r", "reply"), Map.entry("party", "group"),
            Map.entry("gc", "groupchat"), Map.entry("pc", "groupchat"), Map.entry("block", "ignore"),
            Map.entry("bc", "broadcast"), Map.entry("spy", "socialspy"), Map.entry("g", "global"),
            Map.entry("l", "local"));

    public static final Set<String> COMMANDS = Set.of(
            "channel", "ch", "message", "msg", "tell", "w", "reply", "r", "me", "group", "party",
            "groupchat", "gc", "pc", "ignore", "block", "dmtoggle", "broadcast", "bc", "clearchat", "socialspy", "spy",
            "global", "g", "local", "l", "apolune");

    private ChatCommandNames() {
    }

    public static String canonical(String name) {
        return ALIASES.getOrDefault(name, name);
    }

    public static String permission(String name) {
        String canonical = canonical(name);
        return "apolune.command." + (canonical.equals("global") || canonical.equals("local") ? "channel" : canonical);
    }
}
