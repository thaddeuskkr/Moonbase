package dev.tkkr.moonbase.velocity.delivery;

import dev.tkkr.moonbase.core.model.ResolvedPlaceholder;
import dev.tkkr.moonbase.placeholder.PlaceholderToken;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;

final class MessagePlaceholders {
    private final Map<String, Component> templateValues = new HashMap<>();
    private final Map<String, Component> playerValues = new HashMap<>();

    MessagePlaceholders(List<ResolvedPlaceholder> resolved) {
        for (ResolvedPlaceholder value : resolved) {
            PlaceholderToken token = PlaceholderToken.parse(value.token());
            try {
                Component component = token.provider() == PlaceholderToken.Provider.PAPI
                        ? LegacyComponentSerializer.legacySection().deserialize(value.value())
                        : GsonComponentSerializer.gson().deserialize(value.value());
                templateValues.put(value.token(), component);
                if (value.playerInput()) {
                    playerValues.put(value.token(), component);
                }
            } catch (RuntimeException invalidComponent) {
                // Leave the original token visible when the origin sent an unreadable component.
            }
        }
    }

    Component replaceInPlayerChat(Component content) {
        if (playerValues.isEmpty()) {
            return content;
        }
        return content.replaceText(TextReplacementConfig.builder().match(PlaceholderToken.pattern())
                .replacement((match, literal) -> playerValues.getOrDefault(match.group(), literal.build()))
                .build());
    }

    String insertInTemplate(String template, TagResolver.Builder tags) {
        if (templateValues.isEmpty()) {
            return template;
        }
        Matcher matches = PlaceholderToken.pattern().matcher(template);
        StringBuilder result = new StringBuilder();
        int index = 0;
        while (matches.find()) {
            Component component = templateValues.get(matches.group());
            if (component != null) {
                String tagName = "moonbase-external-" + index++;
                tags.resolver(Placeholder.component(tagName, component));
                matches.appendReplacement(result, "<" + tagName + ">");
            }
        }
        return matches.appendTail(result).toString();
    }
}
