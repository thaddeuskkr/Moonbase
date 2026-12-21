package dev.tkkr.moonbase.utility;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One pass over player text. Never interpret a replacement as a template or another token. */
public final class ChatTokens {
    private static final Map<String, String> EMOJI = Map.ofEntries(
            Map.entry("rofl", "🤣"), Map.entry("joy", "😂"), Map.entry("sob", "😭"), Map.entry("skull", "💀"),
            Map.entry("heart", "❤"), Map.entry("broken_heart", "💔"), Map.entry("fire", "🔥"), Map.entry("eyes", "👀"),
            Map.entry("smile", "😄"), Map.entry("grin", "😁"), Map.entry("laughing", "😆"), Map.entry("cry", "😢"),
            Map.entry("wink", "😉"), Map.entry("thinking", "🤔"), Map.entry("sweat_smile", "😅"), Map.entry("pleading_face", "🥺"),
            Map.entry("sunglasses", "😎"), Map.entry("heart_eyes", "😍"), Map.entry("rage", "😡"), Map.entry("scream", "😱"),
            Map.entry("wave", "👋"), Map.entry("clap", "👏"), Map.entry("pray", "🙏"), Map.entry("ok_hand", "👌"),
            Map.entry("thumbsup", "👍"), Map.entry("+1", "👍"), Map.entry("thumbsdown", "👎"), Map.entry("-1", "👎"),
            Map.entry("tada", "🎉"), Map.entry("sparkles", "✨"), Map.entry("star", "⭐"), Map.entry("100", "💯"),
            Map.entry("rocket", "🚀"), Map.entry("poop", "💩"), Map.entry("clown", "🤡"), Map.entry("muscle", "💪"),
            Map.entry("check", "✅"), Map.entry("x", "❌"), Map.entry("shrug", "🤷"), Map.entry("saluting_face", "🫡"));

    private static final List<String> CODES = EMOJI.keySet().stream().sorted().map(key -> ":" + key + ":").toList();

    // Match only known codes so an unknown prefix cannot consume the opening colon of a real code.
    private static final Pattern TOKEN = Pattern.compile(":(" + EMOJI.keySet().stream().map(Pattern::quote)
            .collect(java.util.stream.Collectors.joining("|")) + "):|\\[ping\\]");

    /** CommandTree handles the case-insensitive prefix and replacement range for the last word. */
    public static List<String> suggestions(String partial) {
        if (partial.startsWith(":")) return CODES;
        if (partial.startsWith("[")) return List.of("[ping]");
        return List.of();
    }

    private ChatTokens() {}

    public static String expand(String text, long ping) {
        if (text.indexOf(':') < 0 && !text.contains("[ping]")) return text;
        Matcher matcher = TOKEN.matcher(text);
        return matcher.replaceAll(match -> {
            String emoji = match.group(1);
            if (emoji != null) return EMOJI.get(emoji);
            return ping < 0 ? "N/A" : ping + " ms";
        });
    }
}
