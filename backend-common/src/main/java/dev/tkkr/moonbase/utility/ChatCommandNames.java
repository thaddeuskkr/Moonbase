package dev.tkkr.moonbase.utility;

import java.util.Map;
import java.util.Set;

public final class ChatCommandNames {
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("ch", "channel"), Map.entry("msg", "message"), Map.entry("tell", "message"),
            Map.entry("w", "message"), Map.entry("m", "message"), Map.entry("t", "message"), Map.entry("pm", "message"),
            Map.entry("whisper", "message"), Map.entry("r", "reply"), Map.entry("action", "me"),
            Map.entry("friend", "friends"), Map.entry("describe", "me"), Map.entry("party", "group"),
            Map.entry("gc", "groupchat"), Map.entry("pc", "groupchat"), Map.entry("block", "ignore"),
            Map.entry("msgtoggle", "dmtoggle"), Map.entry("bc", "broadcast"), Map.entry("bcast", "broadcast"),
            Map.entry("shout", "broadcast"), Map.entry("spy", "socialspy"), Map.entry("g", "global"),
            Map.entry("l", "local"), Map.entry("sbc", "serverbroadcast"), Map.entry("sbcast", "serverbroadcast"));

    public static final Set<String> COMMANDS = Set.of(
            "channel", "ch", "message", "msg", "tell", "w", "m", "t", "pm", "whisper", "reply", "r",
            "me", "action", "describe", "group", "party", "groupchat", "gc", "pc", "ignore", "block",
            "dmtoggle", "msgtoggle", "alert", "broadcast", "bc", "bcast", "shout", "clearchat", "socialspy", "spy",
            "global", "g", "local", "l", "mail", "friends", "friend", "moonbase");

    /** Chat commands that only Velocity registers, because they address the proxy's servers. */
    public static final Set<String> PROXY_COMMANDS = Set.of("serverbroadcast", "sbc", "sbcast");

    private ChatCommandNames() {
    }

    public static String canonical(String name) {
        return ALIASES.getOrDefault(name, name);
    }

    public static String permission(String name) {
        String canonical = canonical(name);
        if (canonical.equals("friends")) return DialogSettings.PERMISSION + ".friends";
        return "moonbase.command." + (canonical.equals("global") || canonical.equals("local") ? "channel" : canonical);
    }
}
