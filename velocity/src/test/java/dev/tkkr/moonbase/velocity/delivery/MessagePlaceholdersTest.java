package dev.tkkr.moonbase.velocity.delivery;

import dev.tkkr.moonbase.core.model.ResolvedPlaceholder;
import dev.tkkr.moonbase.velocity.service.PlayerFormattingService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MessagePlaceholdersTest {
    @Test
    void keepsTemplateOnlyValuesOutOfPlayerChatAndDoesNotReparseProviderOutput() {
        String rich = GsonComponentSerializer.gson().serialize(Component.text("Origin Alice"));
        var values = new MessagePlaceholders(List.of(
                new ResolvedPlaceholder("%server_secret%", "<red>origin-secret", false),
                new ResolvedPlaceholder("<example_name>", rich, true)));
        var tags = TagResolver.builder();
        String template = values.insertInTemplate("<dark_gray>[%server_secret%]</dark_gray> <example_name>", tags);
        var formatted = MiniMessage.miniMessage().deserialize(template, tags.build());
        var playerFormatter = new PlayerFormattingService();
        var player = values.replaceInPlayerChat(playerFormatter.render(
                "<red><example_name></red> %server_secret% <click:run_command:/op>", Set.of("red")));

        assertEquals("[<red>origin-secret] Origin Alice",
                PlainTextComponentSerializer.plainText().serialize(formatted));
        assertEquals("Origin Alice %server_secret% <click:run_command:/op>",
                PlainTextComponentSerializer.plainText().serialize(player));
    }
}
