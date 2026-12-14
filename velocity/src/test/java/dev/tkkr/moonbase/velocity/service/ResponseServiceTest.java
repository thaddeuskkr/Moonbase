package dev.tkkr.moonbase.velocity.service;

import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.config.ConfigLoader;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ResponseServiceTest {
    @TempDir
    Path directory;

    @Test
    void appliesPrefixAndKeepsDynamicTextLiteral() throws Exception {
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService(
                config.formats.responsePrefix, config.messages);

        assertEquals("Moonbase » Active channel set to <red>literal</red>.", plain(
                responses.message(
                        ResponseKey.CHANNEL_ACTIVE_SET,
                        ResponseService.text("channel", "<red>literal</red>"))));
    }

    @Test
    void emptyPrefixDisablesTheGlobalPrefix() throws Exception {
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService("", config.messages);

        assertEquals("Invalid command.", plain(
                responses.message(ResponseKey.ROOT_UNKNOWN)));
    }

    @Test
    void commandArgumentsRemainVisibleInUsageResponses() throws Exception {
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService("", config.messages);

        assertEquals("Usage: /msg <player> <message>", plain(
                responses.message(ResponseKey.DIRECT_USAGE)));
        assertEquals("Usage: /channel <channel> [player]", plain(
                responses.message(ResponseKey.CHANNEL_USAGE)));
        assertEquals("Usage: /group <create|list|join|invite|accept|leave|chat>", plain(
                responses.message(ResponseKey.GROUP_ROOT_USAGE)));
    }

    @Test
    void customMessageAndPrefixAreLoadedFromTheirSeparateFiles() throws Exception {
        AppConfig initial = new ConfigLoader().load(directory);
        Path messagesPath = directory.resolve("messages.yml");
        Files.writeString(messagesPath, Files.readString(messagesPath).replace(
                "<red>Invalid command.</red>",
                "<gold>Choose another command.</gold>"));
        Path configPath = directory.resolve("config.yml");
        Files.writeString(configPath, Files.readString(configPath).replace(
                initial.formats.responsePrefix,
                "<blue>Network » </blue>"));

        AppConfig customized = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService(
                initial.formats.responsePrefix, initial.messages);
        responses.reconfigure(customized.formats.responsePrefix, customized.messages);

        assertEquals("Network » Choose another command.", plain(
                responses.message(ResponseKey.ROOT_UNKNOWN)));
    }

    @Test
    void suggestedCommandsRunWithTheirPlaceholdersWhenClicked() throws Exception {
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService("", config.messages);

        Component accept = responses.backend("request-accept-hint", "", ResponseService.text("player", "Alice"));
        assertEquals("To teleport, type /tpaccept.", plain(accept));
        assertEquals(List.of(ClickEvent.runCommand("/tpaccept Alice")), clicks(accept));

        Component next = responses.backend("mail-next", "", ResponseService.text("command", "/mail read 2"));
        assertEquals("Use /mail read 2 for the next page.", plain(next));
        assertEquals(List.of(ClickEvent.runCommand("/mail read 2")), clicks(next));

        Component quoted = responses.backend("custom", "<click:run_command:\"/msg <player> hi\">go</click>",
                ResponseService.text("player", "a\"b"));
        assertEquals(List.of(ClickEvent.runCommand("/msg a\"b hi")), clicks(quoted));

        assertEquals(List.of(ClickEvent.runCommand("/moonbase help")),
                clicks(responses.message(ResponseKey.ROOT_STATUS_HELP)));
    }

    @Test
    void commandsThatNeedArgumentsFillTheChatBoxWhenClicked() throws Exception {
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService("", config.messages);

        Component usage = responses.message(ResponseKey.DIRECT_USAGE);
        assertEquals("Usage: /msg <player> <message>", plain(usage));
        assertEquals(List.of(ClickEvent.suggestCommand("/msg ")), clicks(usage));

        Component limit = responses.backend("home-limit", "", ResponseService.text("limit", "3"));
        assertEquals("You can only set 3 home(s). Remove one with /delhome or replace an existing one.", plain(limit));
        assertEquals(List.of(ClickEvent.suggestCommand("/delhome ")), clicks(limit));

        Component entry = responses.message(ResponseKey.ROOT_HELP_ENTRY,
                ResponseService.text("usage", "/moonbase channel <channel>"),
                ResponseService.text("suggestion", "/moonbase channel "));
        assertEquals("/moonbase channel <channel>", plain(entry));
        assertEquals(List.of(ClickEvent.suggestCommand("/moonbase channel ")), clicks(entry));
    }

    private static List<ClickEvent> clicks(Component component) {
        List<ClickEvent> clicks = new ArrayList<>();
        if (component.clickEvent() != null) {
            clicks.add(component.clickEvent());
        }
        component.children().forEach(child -> clicks.addAll(clicks(child)));
        return clicks.stream().distinct().toList();
    }

    private static String plain(net.kyori.adventure.text.Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }
}
