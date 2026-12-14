package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.utility.ClickArguments;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class UtilityMessageRenderer {
    private static final Map<String, ChatFormatting> FORMATS = java.util.Arrays.stream(ChatFormatting.values())
            .collect(java.util.stream.Collectors.toUnmodifiableMap(
                    value -> value.name().toLowerCase(Locale.ROOT), value -> value));
    private static final String QUOTED = "'(?:[^'\\\\]|\\\\.)*'|\"(?:[^\"\\\\]|\\\\.)*\"";
    private static final Pattern TAG = Pattern.compile(
            "<(/?)([a-zA-Z0-9_#-]+)((?::(?:" + QUOTED + "|[^<>:'\"]*))*)>");
    private static final Pattern ARGUMENT = Pattern.compile(":(" + QUOTED + "|[^<>:'\"]*)");
    private record Format(String name, Style previous) {
    }

    private UtilityMessageRenderer() {
    }

    static Component render(String template, Map<String, String> placeholders) {
        template = ClickArguments.inline(template, placeholders);
        var output = Component.empty();
        var open = new ArrayDeque<Format>();
        var matcher = TAG.matcher(template);
        Style style = Style.EMPTY;
        int start = 0;
        while (matcher.find()) {
            output.append(Component.literal(template.substring(start, matcher.start())).withStyle(style));
            String name = matcher.group(2).toLowerCase(Locale.ROOT);
            List<String> arguments = arguments(matcher.group(3));
            if (matcher.group(1).isEmpty()) {
                if (arguments.isEmpty() && placeholders.containsKey(name)) {
                    output.append(Component.literal(placeholders.get(name)).withStyle(style));
                } else if (name.equals("reset")) {
                    open.clear();
                    style = Style.EMPTY;
                } else {
                    Style next = apply(style, name, arguments, placeholders);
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

    private static List<String> arguments(String raw) {
        List<String> arguments = new ArrayList<>();
        var matcher = ARGUMENT.matcher(raw);
        while (matcher.find()) {
            arguments.add(ClickArguments.unquote(matcher.group(1)));
        }
        return arguments;
    }

    private static Style apply(Style style, String name, List<String> arguments, Map<String, String> placeholders) {
        if (name.equals("color") || name.startsWith("#")) {
            if (name.equals("color") != (arguments.size() == 1)) {
                return null;
            }
            String color = name.equals("color") ? arguments.getFirst() : name;
            return TextColor.parseColor(color).result().map(style::withColor).orElse(null);
        }
        if (name.equals("click") && arguments.size() == 2) {
            String value = arguments.get(1);
            ClickEvent event = switch (arguments.getFirst().toLowerCase(Locale.ROOT)) {
                case "run_command" -> new ClickEvent.RunCommand(value);
                case "suggest_command" -> new ClickEvent.SuggestCommand(value);
                case "copy_to_clipboard" -> new ClickEvent.CopyToClipboard(value);
                default -> null;
            };
            return event == null ? null : style.withClickEvent(event);
        }
        if (name.equals("hover") && arguments.size() == 2
                && arguments.getFirst().equalsIgnoreCase("show_text")) {
            return style.withHoverEvent(new HoverEvent.ShowText(render(arguments.get(1), placeholders)));
        }
        if (!arguments.isEmpty()) {
            return null;
        }
        ChatFormatting formatting = FORMATS.get(name);
        return formatting == null ? null : style.applyFormat(formatting);
    }
}
