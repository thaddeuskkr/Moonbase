package dev.tkkr.moonbase.format;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only visual tags. Never pass sign input to an operator template renderer. */
public final class SignFormatting {
    public static final String PREFIX = "moonbase.sign.format.";
    public static final List<String> EFFECTS = List.of("hex", "gradient", "rainbow", "reset");
    private static final String CODES = "0123456789abcdefklmnor";
    private static final List<String> STYLES = List.of("obfuscated", "bold", "strikethrough", "underlined", "italic", "reset");
    private static final Pattern CODE = Pattern.compile("(?i)&(#[0-9a-f]{6}|[0-9a-fk-or])");
    private static final Pattern INPUT_CODE = Pattern.compile("(\\\\*)" + CODE.pattern());
    private final Set<String> allowed;

    public SignFormatting(Predicate<String> permission) {
        var granted = new HashSet<String>();
        for (var keys : List.of(PlayerFormats.NAMED_COLORS, PlayerFormats.DECORATIONS, EFFECTS)) {
            for (String key : keys) if (permission.test(PREFIX + key)) granted.add(key);
        }
        allowed = Set.copyOf(granted);
    }

    public boolean allows(String key) {
        return allowed.contains(key);
    }

    public Component render(String line) {
        if (allowed.isEmpty() || line.length() > 384) return Component.text(line);
        var matcher = INPUT_CODE.matcher(line);
        var result = new StringBuilder();
        var decorations = new ArrayList<String>();
        while (matcher.find()) {
            // Leave paired backslashes for MiniMessage. An unpaired one escapes a literal & code.
            String slashes = matcher.group(1);
            if (slashes.length() % 2 != 0) {
                matcher.appendReplacement(result, Matcher.quoteReplacement(slashes.substring(1) + "&" + matcher.group(2)));
                continue;
            }
            String code = matcher.group(2).toLowerCase(Locale.ROOT);
            int index = CODES.indexOf(code);
            String tag = index < 0 ? code : index < 16 ? PlayerFormats.NAMED_COLORS.get(index) : STYLES.get(index - 16);
            if (!allows(index < 0 ? "hex" : tag)) continue;
            // Legacy colours clear legacy decorations. MiniMessage keeps its own nesting.
            var replacement = new StringBuilder(Matcher.quoteReplacement(slashes));
            if (index < 16) {
                for (String previous : decorations.reversed()) replacement.append("</").append(previous).append('>');
                decorations.clear();
            } else if (tag.equals("reset")) {
                decorations.clear();
            } else {
                decorations.add(tag);
            }
            matcher.appendReplacement(result, replacement.append('<').append(tag).append('>').toString());
        }
        matcher.appendTail(result);
        return PlayerFormats.render(result.toString(), allowed);
    }

    /** No Adventure types cross the relocated library boundary on mod loaders. */
    public record Span(String text, Integer color, boolean bold, boolean italic, boolean underline,
                       boolean strike, boolean obfuscated) {}

    public List<Span> spans(String line) {
        return spans(render(line));
    }

    public static List<Span> spans(Component component) {
        var result = new ArrayList<Span>();
        collect(component, Style.empty(), result);
        return result;
    }

    private static void collect(Component component, Style parent, List<Span> result) {
        Style style = component.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (component instanceof TextComponent text && !text.content().isEmpty()) {
            result.add(new Span(text.content(), style.color() == null ? null : style.color().value(),
                    style.hasDecoration(TextDecoration.BOLD), style.hasDecoration(TextDecoration.ITALIC),
                    style.hasDecoration(TextDecoration.UNDERLINED), style.hasDecoration(TextDecoration.STRIKETHROUGH),
                    style.hasDecoration(TextDecoration.OBFUSCATED)));
        }
        for (var child : component.children()) collect(child, style, result);
    }

    /** Sign data stores the rendered styles, not the spelling of the tags used to create them. */
    public String editable(List<Span> spans) {
        if (spans.isEmpty()) return "";
        if (spans.size() == 1) {
            var span = spans.getFirst();
            if (span.color() == null && decorations(span).isEmpty()
                    && !span.text().contains("&") && !span.text().contains("<")) return span.text();
        }
        String effect = effect(spans);
        if (effect != null) return effect;

        var result = new StringBuilder();
        String previous = "";
        for (Span span : spans) {
            String color = colorName(span.color());
            var styles = decorations(span);
            if (!allows("reset") && spans.size() > 1) {
                // Paired MiniMessage tags can end a style without requiring &r.
                if (!color.isEmpty()) styles.addFirst(color);
                for (String tag : styles) result.append('<').append(tag).append('>');
                result.append(escape(span.text()));
                for (String tag : styles.reversed()) result.append("</").append(tag).append('>');
                continue;
            }
            String codes = color.isEmpty() ? "" : color.startsWith("#") ? "&" + color
                    : "&" + CODES.charAt(PlayerFormats.NAMED_COLORS.indexOf(color));
            codes += legacy(styles);
            if (!codes.equals(previous)) {
                if (!previous.isEmpty() && color.isEmpty()) result.append("&r");
                result.append(codes);
                previous = codes;
            }
            result.append(escape(span.text()));
        }
        return result.toString();
    }

    private String colorName(Integer rgb) {
        if (rgb == null) return "";
        var named = NamedTextColor.namedColor(rgb);
        if (named != null) {
            String name = NamedTextColor.NAMES.key(named);
            if (allows(name)) return name;
        }
        return allows("hex") ? "#%06x".formatted(rgb) : "";
    }

    private List<String> decorations(Span span) {
        var styles = new ArrayList<String>();
        if (span.bold() && allows("bold")) styles.add("bold");
        if (span.italic() && allows("italic")) styles.add("italic");
        if (span.underline() && allows("underlined")) styles.add("underlined");
        if (span.strike() && allows("strikethrough")) styles.add("strikethrough");
        if (span.obfuscated() && allows("obfuscated")) styles.add("obfuscated");
        return styles;
    }

    private static String legacy(List<String> styles) {
        var codes = new StringBuilder();
        for (String style : styles) codes.append('&').append(CODES.charAt(16 + STYLES.indexOf(style)));
        return codes.toString();
    }

    private String escape(String text) {
        if (allowed.isEmpty()) return text;
        return CODE.matcher(text.replace("\\", "\\\\").replace("<", "\\<"))
                .replaceAll(match -> Matcher.quoteReplacement("\\" + match.group()));
    }

    /** Restore a scalable effect only when rendering it reproduces every saved character and style. */
    private String effect(List<Span> runs) {
        if (runs.size() < 3 || runs.getFirst().color() == null || runs.getLast().color() == null) return null;
        var text = new StringBuilder(legacy(decorations(runs.getFirst())));
        for (Span run : runs) text.append(escape(run.text()));
        if (allows("rainbow")) {
            String rainbow = "<rainbow>" + text;
            if (spans(rainbow).equals(runs)) return rainbow;
        }
        if (allows("gradient")) {
            String from = colorName(runs.getFirst().color());
            String to = colorName(runs.getLast().color());
            if (!from.isEmpty() && !to.isEmpty()) {
                String gradient = "<gradient:" + from + ":" + to + ">" + text;
                if (spans(gradient).equals(runs)) return gradient;
            }
        }
        return null;
    }
}
