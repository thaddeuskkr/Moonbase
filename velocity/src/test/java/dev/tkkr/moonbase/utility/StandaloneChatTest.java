package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.service.GroupChannels;
import dev.tkkr.moonbase.core.service.StandaloneSocialRepository;
import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.link.BackendSettings;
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
    private boolean hidden;
    private final Player alice = new Player("Alice");
    private final Player bob = new Player("Bob");
    private final Player guest = new Player("Guest");
    private final List<String> prefixes = new ArrayList<>();

    @Test
    void alertsOrAnyDiagnosticGrantStaffMenuAccess() {
        assertTrue(SettingsPanel.staffAvailable("alert"::equals));
        for (String key : SettingsPanel.DIAGNOSTICS) {
            assertTrue(SettingsPanel.staffAvailable(key::equals));
        }
        assertFalse(SettingsPanel.staffAvailable(key -> false));
    }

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
    void deliberateSpeechReachesChatWhileTheSpeakerRemainsHidden() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            chat.joined(alice);
            chat.joined(bob);
            run(chat, alice, "group", "create", "Builders");
            run(chat, bob, "group", "join", "Builders");
            hidden = true;
            assertEquals(List.of(), chat.groupTargets(bob, "kick"));
            assertEquals(List.of("Bob"), chat.groupTargets(alice, "promote"));
            run(chat, alice, "global", "hello everyone");
            run(chat, alice, "gc", "hello builders");
            assertTrue(bob.heard("hello everyone"));
            assertTrue(bob.heard("hello builders"));
            assertFalse(guest.heard("hello builders"));
            run(chat, bob, "msg", "Alice", "private reply");
            assertFalse(alice.heard("private reply"));
            chat.close();
        }
    }

    @Test
    void hiddenLoginWaitsForUnvanishAndAllowsDeliberateVoiceWhileHidden() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            run(chat, alice, "group", "create", "Builders");
            var rooms = new GroupVoiceTest.Rooms();
            rooms.connected = true;
            chat.voice.ready(rooms);
            hidden = true;
            chat.joined(alice);
            assertEquals(0, rooms.automaticJoins);
            hidden = false;
            chat.visibilityChanged(alice, false);
            var members = rooms.members.values().iterator().next();
            assertTrue(members.containsKey(alice.id()));
            assertEquals(1, rooms.automaticJoins);
            hidden = true;
            chat.visibilityChanged(alice, true);
            assertTrue(members.isEmpty());
            run(chat, alice, "group", "voice");
            assertTrue(members.containsKey(alice.id()));
            run(chat, alice, "group", "voice", "leave");
            run(chat, alice, "moonbase", "settings", "voiceautojoin", "off");
            hidden = false;
            chat.visibilityChanged(alice, false);
            assertTrue(members.isEmpty());
            assertEquals(1, rooms.automaticJoins);
            chat.close();
        }
    }

    @Test
    void groupVoiceIsOptionalOnStandaloneServers() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            run(chat, alice, "group", "create", "Crew");
            run(chat, alice, "group", "voice");
            assertTrue(prefixes.getLast().contains("Group voice is unavailable"));
            assertEquals(List.of("Crew"), chat.membershipNames(alice));
            chat.close();
        }
    }

    @Test
    void commandsAndNormalChatShareRoutesPermissionsAndPersistentState() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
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
    void onlyTheSelectedTagAppearsInPublicChatAndUnsafeStylesAreRejected() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            run(chat, alice, "group", "create", "Builders");
            run(chat, alice, "group", "tag", "SUN");
            run(chat, alice, "group", "colour", "aqua");
            run(chat, alice, "group", "tag", "<red>");
            assertTrue(prefixes.getLast().contains("Use /group tag"));
            chat.intercept(alice, "morning");
            assertTrue(prefixes.getLast().contains("<aqua>[<tag>]</aqua>"));
            assertTrue(clicks.contains("/profile Alice"));
            run(chat, alice, "group", "create", "Friends");
            run(chat, alice, "group", "switch", "Friends");
            chat.intercept(alice, "evening");
            assertFalse(prefixes.getLast().contains("<tag>"));
        }
    }

    @Test
    void groupStyleLeavesCommandsInCustomChatTemplatesIntact() throws Exception {
        var template = "<click:run_command:\"/profile <sender>\"><white><sender></white></click> "
                + "<click:suggest_command:'/channel <channel> '><channel></click> <message>";
        var settings = new BackendSettings("", true, Map.of("standalone-chat", template));
        try (var link = BackendLink.start(settings, MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            run(chat, alice, "group", "create", "Builders");
            run(chat, alice, "group", "tag", "SUN");
            run(chat, alice, "group", "colour", "aqua");
            chat.intercept(alice, "morning");
            assertTrue(clicks.contains("/profile Alice"));
            assertTrue(prefixes.getLast().contains("<white><aqua>[<tag>]</aqua> <sender></white>"));
            run(chat, alice, "gc", "hello");
            assertTrue(prefixes.getLast().contains("'/channel <channel> '><aqua><channel></aqua>"));
        }
    }

    @Test
    void wildcardChangesOnlyVisibleEligiblePlayersAndPersistsTheirSelections() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            hidden = true;
            run(chat, bob, "channel", "global", "*");
            assertTrue(prefixes.getLast().contains("permission"));
            run(chat, guest, "moonbase", "channel", "g", "*");
            assertEquals(List.of("Guest:global:2:0"), summaries);
            run(chat, bob, "group", "create", "Builders");
            run(chat, guest, "ch", "Builders", "**");
            assertTrue(prefixes.getLast().contains("cannot be targeted"));
            assertEquals(List.of("Guest:global:2:0"), summaries);
            run(chat, guest, "ch", "Builders", "*");
            assertEquals("Guest:builders:1:1", summaries.getLast());
            chat.close();
            var saved = new StandaloneSocialRepository(directory.resolve("chat-state.properties"));
            assertEquals("local", saved.settings(alice.id(), "local").toCompletableFuture().join().activeChannel());
            assertEquals("global", saved.settings(guest.id(), "local").toCompletableFuture().join().activeChannel());
            assertTrue(GroupChannels.groupId(
                    saved.settings(bob.id(), "local").toCompletableFuture().join().activeChannel()).isPresent());
        }
    }

    @Test
    void switchesAndSendsToSpecificGroupsAcrossRestart() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            run(chat, alice, "group", "create", "Friends");
            run(chat, bob, "group", "join", "Friends");
            run(chat, alice, "group", "create", "Builders");
            run(chat, guest, "group", "join", "Builders");
            run(chat, alice, "gc", "first");
            assertTrue(bob.heard("first"));
            assertFalse(guest.heard("first"));
            run(chat, alice, "group", "send", "Builders", "second");
            assertTrue(guest.heard("second"));
            assertFalse(bob.heard("second"));
            run(chat, alice, "channel", "Friends");
            run(chat, alice, "group", "switch", "Builders");
            run(chat, alice, "group", "promote", "Guest");
            chat.checkpoint();
            var restarted = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            assertEquals(List.of("Builders", "Friends"), restarted.membershipNames(alice));
            restarted.intercept(alice, "after");
            assertTrue(guest.heard("after"));
            assertFalse(bob.heard("after"));
            run(restarted, alice, "group", "disband");
            assertEquals(2, restarted.membershipNames(alice).size());
            run(restarted, alice, "group", "disband", "Builders");
            assertEquals(List.of("Friends"), restarted.membershipNames(alice));
        }
    }

    @Test
    void socialSpyTogglesWithoutAnArgumentAndSetsExplicitValues() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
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
        try (var link = BackendLink.start(new BackendSettings("P ", true, Map.of()), MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            assertTrue(chat.intercept(alice, "hi"));
            run(chat, alice, "msg", "Bob", "hello");
            run(chat, alice, "dmtoggle");

            assertTrue(prefixes.contains("|<gray>[<channel>] <click:run_command:\"/profile <sender>\"><sender></click> »</gray> <message>"));
            assertTrue(prefixes.contains("|<gray>[You → <target>]</gray> <message>"));
            assertTrue(prefixes.stream().anyMatch(line -> line.startsWith("P |") && line.contains("Direct messages")));
        }
    }

    @Test
    void panelsFollowTheSelectedGroupAndCurrentRole() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            chat.joined(alice);
            chat.joined(bob);
            chat.joined(guest);
            run(chat, alice, "group", "create", "Builders");
            run(chat, bob, "group", "join", "Builders");
            run(chat, guest, "group", "join", "Builders");
            prefixes.clear();
            run(chat, bob, "group", "members");
            assertFalse(prefixes.toString().contains("[Kick]"));
            run(chat, alice, "group", "promote", "Bob");
            prefixes.clear();
            run(chat, bob, "group", "members");
            assertTrue(prefixes.toString().contains("[Kick]"));
            assertFalse(prefixes.toString().contains("[Ban]"));
            prefixes.clear();
            run(chat, alice, "group", "settings");
            assertTrue(prefixes.toString().contains("[Disband]"));
            assertFalse(prefixes.toString().contains("[Hide]"));
            run(chat, alice, "group", "password", "test-pass");
            run(chat, alice, "group", "settings");
            assertTrue(prefixes.toString().contains("[Hide]"));
            prefixes.clear();
            run(chat, bob, "group", "settings");
            assertTrue(prefixes.toString().contains("[Leave group]"));
            assertFalse(prefixes.toString().contains("[Disband]"));
        }
    }

    @Test
    void groupDialogUsesPrivateSubmissionAndBindsPasswordChangesToTheSelectedGroup() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            var input = new java.util.concurrent.atomic.AtomicReference<java.util.function.Consumer<String>>();
            chat.passwordPrompt((sender, title, submit) -> input.set(submit));
            run(chat, alice, "group", "create", "Team", "?");
            input.get().accept("secret-team");
            run(chat, alice, "group", "settings");
            assertTrue(clicks.contains("/group password"));
            run(chat, alice, "group", "password");
            input.get().accept("secret-new");
            run(chat, alice, "group", "listing", "on");
            run(chat, bob, "group", "list");
            assertTrue(clicks.contains("/group join Team ?"));
            run(chat, bob, "group", "join", "Team", "?");
            input.get().accept("secret-new");
            assertTrue(bob.heard("Joined Team."));
            run(chat, alice, "group", "password");
            run(chat, alice, "group", "create", "Another");
            run(chat, alice, "group", "switch", "Another");
            input.get().accept("secret-stale");
            assertTrue(alice.heard("Your selected group changed. Open its settings again."));
            chat.checkpoint();
            assertFalse(java.nio.file.Files.readString(directory.resolve("chat-state.properties")).contains("secret-"));
            assertFalse(clicks.toString().contains("secret-"));
        }
    }

    @Test
    void visitorPanelRequiresVisibleNamesAndRemovesById() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
            var platform = platform();
            var commands = new UtilityCommands<>(platform, link::settings, directory, false, Clock.systemUTC(), ignored -> {});
            var chat = new StandaloneChat<>(platform, link, directory, Clock.systemUTC(), ignored -> {}, commands::known, commands);
            chat.joined(alice);
            chat.joined(bob);
            run(chat, bob, "moonbase", "settings", "trusted", "add", "Ali");
            run(chat, bob, "moonbase", "settings", "trusted", "add", "Bob");
            assertTrue(commands.teleportPreferences().get(bob.id()).trusted().isEmpty());
            run(chat, bob, "moonbase", "settings", "trusted", "add", "Alice");
            assertTrue(clicks.contains("/moonbase settings trusted remove " + alice.id()));
            assertTrue(commands.teleportPreferences().get(bob.id()).trusted().contains(alice.id()));
            run(chat, bob, "moonbase", "settings", "trusted", "remove", alice.id().toString());
            assertTrue(commands.teleportPreferences().get(bob.id()).trusted().isEmpty());
        }
    }

    @Test
    void subscriptionsControlIncomingMessagesIndependentlyOfTheSendingChannel() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            chat.joined(alice);
            chat.joined(bob);
            run(chat, bob, "moonbase", "settings", "channels", "global", "off");
            run(chat, alice, "global", "muted");
            run(chat, alice, "local", "local message");
            run(chat, bob, "global", "sent");
            assertFalse(bob.heard("muted"));
            assertTrue(bob.heard("local message"));
            assertTrue(alice.heard("sent"));
            assertTrue(bob.heard("sent"));
            run(chat, bob, "moonbase", "settings", "channels", "global", "on");
            run(chat, alice, "global", "restored");
            assertTrue(bob.heard("restored"));
        }
    }

    @Test
    void settingsRespectRolesAndMuteOnlyTheChosenGroup() throws Exception {
        try (var link = BackendLink.start(new BackendSettings("", true, Map.of()), MoonbaseLog.NONE)) {
            var chat = new StandaloneChat<>(platform(), link, directory, Clock.systemUTC(), ignored -> {});
            chat.joined(alice);
            chat.joined(bob);
            run(chat, alice, "moonbase");
            assertFalse(prefixes.toString().contains("[Staff]"));
            run(chat, guest, "moonbase");
            assertTrue(prefixes.toString().contains("[Staff]"));
            for (String restricted : List.of("doctor", "debug", "network")) {
                run(chat, alice, "moonbase", restricted);
                assertTrue(prefixes.getLast().contains("permission"));
            }
            run(chat, alice, "moonbase", "staff", "socialspy", "on");
            assertTrue(prefixes.getLast().contains("permission"));
            run(chat, alice, "group", "create", "Team");
            run(chat, bob, "group", "join", "Team");
            run(chat, bob, "moonbase", "settings", "groups");
            String action = clicks.stream().filter(cmd -> cmd.startsWith("/moonbase settings groups ")
                    && cmd.endsWith(" off")).findFirst().orElseThrow();
            run(chat, bob, "moonbase", action.substring("/moonbase ".length()).split(" "));
            run(chat, alice, "group", "rename", "Renamed");
            run(chat, alice, "gc", "muted text");
            assertFalse(bob.heard("muted text"));
            run(chat, alice, "global", "still visible");
            assertTrue(bob.heard("still visible"));
            run(chat, bob, "moonbase", "settings", "notifications");
            for (String notice : List.of("deaths", "advancements")) {
                assertTrue(clicks.contains("/moonbase settings " + notice + " off"));
                assertTrue(chat.receives(bob.id(), notice));
                run(chat, bob, "moonbase", "settings", notice, "off");
                assertFalse(chat.receives(bob.id(), notice));
                assertTrue(chat.receives(alice.id(), notice));
            }
            run(chat, bob, "ignore", "Alice");
            run(chat, bob, "moonbase", "settings", "ignored");
            assertTrue(clicks.contains("/moonbase settings ignored remove " + alice.id()));
            run(chat, bob, "moonbase", "settings", "ignored", "remove", alice.id().toString());
            run(chat, alice, "global", "unblocked text");
            assertTrue(bob.heard("unblocked text"));
        }
    }

    private final List<String> summaries = new ArrayList<>();
    private final List<String> clicks = new ArrayList<>();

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
                            || args[1].equals("moonbase.command.tpauto")
                            || args[1].equals("moonbase.command.channel.others")
                            || (args[0] == guest && args[1].equals("moonbase.command.channel.all"))
                            || (args[0] == guest && args[1].equals(StandaloneChat.permission("socialspy")));
                    case "vanished" -> hidden && args[0] == alice;
                    case "schedule" -> { ((Runnable) args[1]).run(); yield null; }
                    case "canSee" -> !hidden || args[1] != alice || args[0] == alice;
                    case "find" -> players.stream().filter(player ->
                            player.id().equals(args[0]) || player.name().equals(args[0])).findFirst().orElse(null);
                    case "message" -> {
                        var values = (Map<String, String>) args[3];
                        if (values.containsKey("updated")) {
                            summaries.add(((Player) args[0]).name() + ":" + values.get("channel")
                                    + ":" + values.get("updated") + ":" + values.get("skipped"));
                        }
                        if (values.get("message") != null) {
                            ((Player) args[0]).output().add(values.get("message"));
                        }
                        String rendered = ClickArguments.inline((String) args[2], values);
                        var matcher = java.util.regex.Pattern.compile("<click:run_command:\"([^\"]+)\">").matcher(rendered);
                        while (matcher.find()) {
                            clicks.add(matcher.group(1));
                        }
                        prefixes.add(args[1] + "|" + args[2]);
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
