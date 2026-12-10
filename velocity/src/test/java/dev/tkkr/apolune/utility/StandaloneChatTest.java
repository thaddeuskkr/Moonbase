package dev.tkkr.apolune.utility;

import dev.tkkr.apolune.link.ApoluneLog;
import dev.tkkr.apolune.link.BackendLink;
import dev.tkkr.apolune.link.BackendSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StandaloneChatTest {
    private record Player(UUID id, String name, List<String> output) {
        private Player(String name) {
            this(UUID.randomUUID(), name, new ArrayList<>());
        }

        boolean heard(String message) {
            return output.contains(message);
        }
    }

    @TempDir Path directory;
    private final Player alice = new Player("Alice");
    private final Player bob = new Player("Bob");
    private final Player guest = new Player("Guest");
    private final List<String> prefixes = new ArrayList<>();

    @Test
    void keepsChatAndUtilityNamesDistinctInBothModes() {
        var standalone = UtilityCommands.backendCommands(false);
        var linked = UtilityCommands.backendCommands(true);
        assertEquals(standalone.size(), standalone.stream().distinct().count());
        assertTrue(standalone.containsAll(ChatCommandNames.COMMANDS));
        assertTrue(Collections.disjoint(linked, ChatCommandNames.COMMANDS));
        assertTrue(Collections.disjoint(linked, UtilityCommands.PROXY_COMMANDS));
        assertTrue(Collections.disjoint(linked, UtilityCommands.NETWORK_ACTIVITY_COMMANDS));
        assertEquals("groupchat", ChatCommandNames.canonical("gc"));
        assertTrue(linked.contains("serverinfo"));
    }

    @Test
    void commandsAndNormalChatShareRoutesPermissionsAndPersistentState() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, 60, Map.of()), ApoluneLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            run(chat, alice, "msg", "Bob", "first");
            run(chat, bob, "r", "reply");
            assertTrue(bob.heard("first"));
            assertTrue(alice.heard("reply"));

            run(chat, alice, "group", "create", "builders", "secret");
            run(chat, alice, "group", "invite", "Bob");
            run(chat, bob, "group", "accept", "builders");
            run(chat, bob, "gc");
            assertTrue(chat.intercept(bob, "private group message"));
            assertTrue(alice.heard("private group message"));
            assertFalse(guest.heard("private group message"));

            run(chat, alice, "ignore", "Bob");
            run(chat, bob, "dmtoggle");
            chat.checkpoint();

            var restarted = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            assertTrue(restarted.intercept(bob, "ignored in group"));
            assertFalse(alice.heard("ignored in group"));
            assertFalse(guest.heard("ignored in group"));
            run(restarted, alice, "msg", "Bob", "disabled dm");
            assertFalse(bob.heard("disabled dm"));
        }
    }

    @Test
    void socialSpyTogglesWithoutAnArgumentAndSetsExplicitValues() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, 60, Map.of()), ApoluneLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});

            run(chat, guest, "spy");
            run(chat, alice, "msg", "Bob", "toggled on");
            assertTrue(guest.heard("toggled on"));

            run(chat, guest, "socialspy");
            run(chat, alice, "msg", "Bob", "toggled off");
            assertFalse(guest.heard("toggled off"));

            run(chat, guest, "socialspy", "on");
            run(chat, guest, "socialspy", "on");
            run(chat, alice, "msg", "Bob", "explicitly enabled");
            assertTrue(guest.heard("explicitly enabled"));

            run(chat, guest, "socialspy", "off");
            run(chat, guest, "socialspy", "off");
            run(chat, alice, "msg", "Bob", "explicitly disabled");
            assertFalse(guest.heard("explicitly disabled"));
        }
    }

    @Test
    void chatLinesOmitTheResponsePrefix() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("P ", true, 60, Map.of()), ApoluneLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            assertTrue(chat.intercept(alice, "hi"));
            run(chat, alice, "msg", "Bob", "hello");
            run(chat, alice, "dmtoggle");

            assertTrue(prefixes.contains("|<gray>[<channel>] <sender> »</gray> <message>"));
            assertTrue(prefixes.contains("|<gray>[You → <target>]</gray> <message>"));
            assertTrue(prefixes.stream().anyMatch(line -> line.startsWith("P |") && line.contains("Direct messages")));
        }
    }

    private void run(StandaloneChat<Player> chat, Player actor, String alias, String... args) {
        chat.execute(actor, alias, args, UtilityCommands.COMMANDS);
    }

    @SuppressWarnings("unchecked")
    private UtilityCommands.Platform<Player> platform() {
        List<Player> players = List.of(alice, bob, guest);
        return (UtilityCommands.Platform<Player>) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{UtilityCommands.Platform.class}, (ignored, method, args) -> switch (method.getName()) {
                    case "id" -> ((Player) args[0]).id();
                    case "name" -> ((Player) args[0]).name();
                    case "players" -> players;
                    case "allowed" -> StandaloneChat.publiclyAvailable((String) args[1])
                            || (args[0] == guest && args[1].equals(StandaloneChat.permission("socialspy")));
                    case "canSee" -> true;
                    case "find" -> players.stream().filter(player ->
                            player.id().equals(args[0]) || player.name().equals(args[0])).findFirst().orElse(null);
                    case "message" -> {
                        var values = (Map<String, String>) args[3];
                        if (values.get("message") != null) {
                            ((Player) args[0]).output().add(values.get("message"));
                        }
                        prefixes.add(args[1] + "|" + args[2]);
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
