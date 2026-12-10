package dev.tkkr.moonbase.minecraft;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class UtilityMessageRenderer {
    private static final Map<String, ChatFormatting> FORMATS = java.util.Arrays.stream(ChatFormatting.values())
            .collect(java.util.stream.Collectors.toUnmodifiableMap(
                    value -> value.name().toLowerCase(Locale.ROOT), value -> value));
    private static final Pattern TAG = Pattern.compile("<(/?)([a-zA-Z0-9_#-]+)(?::([^<>]+))?>");
    private record Format(String name, Style previous) {
    }

    private UtilityMessageRenderer() {
    }

    static Component render(String template, Map<String, String> placeholders) {
        var output = Component.empty();
        var open = new ArrayDeque<Format>();
        var matcher = TAG.matcher(template);
        Style style = Style.EMPTY;
        int start = 0;
        while (matcher.find()) {
            output.append(Component.literal(template.substring(start, matcher.start())).withStyle(style));
            String name = matcher.group(2).toLowerCase(Locale.ROOT);
            String argument = matcher.group(3);
            if (matcher.group(1).isEmpty()) {
                if (argument == null && placeholders.containsKey(name)) {
                    output.append(Component.literal(placeholders.get(name)).withStyle(style));
                } else if (name.equals("reset")) {
                    open.clear();
                    style = Style.EMPTY;
                } else {
                    Style next = apply(style, name, argument);
                    if (next == null) {
                        output.append(Component.literal(matcher.group()).withStyle(style));
                    } else {
                        open.push(new Format(name, style));
                        style = next;
                    }
                }
            } else if (open.stream().anyMatch(format -> format.name().equals(name))) {
                Format format;
                do {
                    format = open.pop();
                } while (!format.name().equals(name));
                style = format.previous();
            } else {
                output.append(Component.literal(matcher.group()).withStyle(style));
            }
            start = matcher.end();
        }
        return output.append(Component.literal(template.substring(start)).withStyle(style));
    }

    private static Style apply(Style style, String name, String argument) {
        if (name.equals("color") || name.startsWith("#")) {
            String color = name.equals("color") ? argument : name;
            if (color == null) {
                return null;
            }
            return TextColor.parseColor(color).result().map(style::withColor).orElse(null);
        }
        if (argument != null) {
            return null;
        }
        ChatFormatting formatting = FORMATS.get(name);
        return formatting == null ? null : style.applyFormat(formatting);
    }
}
