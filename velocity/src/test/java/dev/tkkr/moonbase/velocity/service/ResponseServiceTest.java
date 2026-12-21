package dev.tkkr.moonbase.velocity.service;

import dev.tkkr.moonbase.utility.Dashboard;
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
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResponseServiceTest {
    @TempDir
    Path directory;

    @Test
    void nestedDeliveryFailuresUseSpecificFeedbackOrTheCallersFallback() throws Exception {
        var responses = new ResponseService("", new ConfigLoader().load(directory).messages);
        var item = new ItemLinkService.ItemLinkException("empty");
        var coords = new CoordinateService.CoordinateException("stale");
        assertEquals(responses.message(ResponseKey.FEEDBACK_ITEM_LINK_FAILED),
                responses.deliveryFailure(new CompletionException(new ExecutionException(item)), ResponseKey.BROADCAST_FAILED));
        assertEquals(responses.message(ResponseKey.FEEDBACK_COORDINATE_FAILED),
                responses.deliveryFailure(new ExecutionException(coords), ResponseKey.FEEDBACK_DELIVERY_FAILED));
        assertEquals(responses.message(ResponseKey.BROADCAST_FAILED),
                responses.deliveryFailure(new IllegalStateException(), ResponseKey.BROADCAST_FAILED));
    }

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
        assertEquals("Usage: /group <create|list|mine|members|settings|voice|homes|home|sethome|delhome|tag|colour|switch|join|invite|invites|accept|decline|revoke|leave|chat|send|kick|ban|unban|bans|promote|demote|transfer|rename|privacy|password|listing|disband>", plain(
                responses.message(ResponseKey.GROUP_ROOT_USAGE)));
    }

    @Test
    void customMessageAndPrefixAreLoadedFromMessages() throws Exception {
        AppConfig initial = new ConfigLoader().load(directory);
        Path messagesPath = directory.resolve("messages.yml");
        Files.writeString(messagesPath, Files.readString(messagesPath)
                .replace("<red>Invalid command.</red>", "<gold>Choose another command.</gold>")
                .replace(initial.formats.responsePrefix, "<blue>Network » </blue>"));

        AppConfig customized = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService(
                initial.formats.responsePrefix, initial.messages);
        responses.reconfigure(customized.formats.responsePrefix, customized.messages);

        assertEquals("Network » Choose another command.", plain(
                responses.message(ResponseKey.ROOT_UNKNOWN)));
    }

    @Test
    void discordCodeCanBeReadOnHoverOrCopiedWithoutAppearingInPlainChat() throws Exception {
        var responses = new ResponseService("", new ConfigLoader().load(directory).messages);
        String code = "K7MP-9XRT";
        Component prompt = responses.message(ResponseKey.DISCORD_CODE, ResponseService.text("code", code));
        assertTrue(!plain(prompt).contains(code));
        assertEquals(List.of(ClickEvent.copyToClipboard(code)), clicks(prompt));
        assertTrue(showsOnHover(prompt, code));
    }

    private static boolean showsOnHover(Component component, String code) {
        var hover = component.hoverEvent();
        if (hover != null && hover.value() instanceof Component text && plain(text).equals(code)) return true;
        return component.children().stream().anyMatch(child -> showsOnHover(child, code));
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

    @Test
    void panelsMatchStandaloneDefaultsAndOnlySuggestDestructiveActions() throws Exception {
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService("", config.messages);
        for (Dashboard row : Dashboard.values()) {
            assertEquals(row.fallback(), config.messages.templates().get("backend." + row.key()), row.key());
        }
        Component letter = responses.backend("mail-entry", "", ResponseService.text("sender", "Alex"),
                ResponseService.text("number", "3"), ResponseService.text("reference", "original-id"), ResponseService.text("age", "2m"),
                ResponseService.text("message", "<click:run_command:/op>"));
        assertEquals(List.of(ClickEvent.suggestCommand("/mail send Alex "), ClickEvent.suggestCommand("/mail clear original-id")),
                clicks(letter));
        List<Component> messages = new ArrayList<>();
        Dashboard.Output out = responses.dashboard(messages::add);
        Dashboard.FRIENDS.send(out, java.util.Map.of("incoming", "2", "outgoing", "1"));
        assertEquals(List.of("/friends online", "/friends available", "/friends requests", "/friends sent")
                .stream().map(ClickEvent::runCommand).toList(), clicks(messages.getLast()));
        assertTrue(plain(messages.getLast()).endsWith("[Online] [Add] [Requests: 2] [Sent: 1]"));
        messages.clear();
        Dashboard.PROMOTE.send(out, java.util.Map.of("player", "Alex", "role", "member"));
        assertEquals(List.of(ClickEvent.runCommand("/profile Alex"), ClickEvent.suggestCommand("/group promote Alex"), ClickEvent.suggestCommand("/group kick Alex"),
                ClickEvent.suggestCommand("/group ban Alex")), clicks(messages.getFirst()));
        Dashboard.MANAGE.send(out, java.util.Map.of("destination", "base", "target", "base", "travel", "/home base"));
        assertEquals(List.of(ClickEvent.runCommand("/home base"), ClickEvent.suggestCommand("/renamehome base "),
                ClickEvent.suggestCommand("/delhome base")), clicks(messages.getLast()));
    }

    @Test
    void mainMenuKeepsThreeCompactSectionsAndFiltersActions() throws Exception {
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService(config.formats.responsePrefix, config.messages);
        List<Component> lines = new ArrayList<>();
        Dashboard.Output out = responses.dashboard(lines::add);
        var summary = new Dashboard.Summary("Builders", "Local", "base", 2, 3);
        Dashboard.menu(out, "tkkr", command -> !command.equals("staff"), summary);
        assertEquals(List.of(
                "━━━━━━━━━━ Moonbase ━━━━━━━━━━\n  Welcome back, tkkr!",
                "  CHAT & SOCIAL\n  [Groups 2]  [Friends]  [Channels]  [Mail 3]  [Discord]",
                "  TRAVEL\n  [Homes]  [Warps]  [Spawn]",
                "  PLAYER\n  [Profile]  [Playtime]  [Settings]  [Help]",
                "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"), lines.stream().map(ResponseServiceTest::plain).toList());
        assertEquals(List.of("/group", "/friends", "/channel", "/mail", "/discord", "/homes", "/warps", "/spawn", "/profile", "/playtime",
                "/moonbase settings", "/moonbase help").stream().map(ClickEvent::runCommand).toList(),
                lines.stream().flatMap(line -> clicks(line).stream()).toList());

        lines.clear();
        Dashboard.menu(out, "Alex", command -> command.equals("warps") || command.equals("staff"), summary);
        assertEquals(4, lines.size());
        assertEquals("  TRAVEL\n  [Warps]", plain(lines.get(1)));
        assertEquals(List.of(ClickEvent.runCommand("/moonbase help"),
                ClickEvent.runCommand("/moonbase staff")), clicks(lines.get(2)));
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
