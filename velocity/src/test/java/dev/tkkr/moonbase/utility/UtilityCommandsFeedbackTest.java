package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.link.BackendActions.Type;
import dev.tkkr.moonbase.link.BackendSettings;
import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.link.MoonbaseLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UtilityCommandsFeedbackTest {
    private record Player(UUID id, String name) {
    }

    @TempDir Path directory;
    private final Player alice = new Player(UUID.randomUUID(), "Alice");
    private final Player bob = new Player(UUID.randomUUID(), "Bob");
    private final List<String> output = new ArrayList<>();
    private final List<String> addressed = new ArrayList<>();
    private final List<String> clicks = new ArrayList<>();
    private final AtomicReference<UtilityCommands.Position> position =
            new AtomicReference<>(new UtilityCommands.Position("world", 1, 64, 2, 0, 0));
    private final AtomicReference<BackendSettings> settings = new AtomicReference<>(new BackendSettings("", true, Map.of()));
    private final java.util.Set<String> denied = new java.util.HashSet<>(java.util.Set.of(
            "moonbase.bypass.teleport_delay", "moonbase.bypass.teleport_cooldown", "moonbase.bypass.item_blacklist",
            "moonbase.homes.unlimited"));
    private final List<Runnable> scheduled = new ArrayList<>();
    /** Destinations nobody can stand at, and ones a falling player would not survive. */
    private final java.util.Set<UtilityCommands.Position> unsafe = new java.util.HashSet<>();
    private final java.util.Set<UtilityCommands.Position> unsupported = new java.util.HashSet<>();
    private final AtomicReference<UtilityCommands.Position> nearest = new AtomicReference<>();
    private final List<UtilityCommands.Position> teleports = new ArrayList<>();
    private final List<String> gameplay = new ArrayList<>();
    private final List<String> brightness = new ArrayList<>();
    private final java.util.Set<Player> vanished = new java.util.HashSet<>();
    private int vanishChanges;
    private long idleMillis;
    private final java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(1_000_000);
    private final Clock clock = new Clock() {
        @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(now.get()); }
    };

    private void configure(UtilitySettings utilities) {
        settings.set(new BackendSettings("", true, Map.of(), java.util.Set.of(), utilities));
    }

    private static UtilitySettings utilities(String... properties) {
        var values = new java.util.Properties();
        for (int index = 0; index < properties.length; index += 2) {
            values.setProperty(properties[index], properties[index + 1]);
        }
        return UtilitySettings.read(values);
    }

    /** Advances the clock and runs the scheduled game-thread tasks that are due, as a server tick loop would. */
    private void advance(long millis) {
        now.addAndGet(millis);
        var due = new ArrayList<>(scheduled);
        scheduled.clear();
        due.forEach(Runnable::run);
    }

    @Test
    void detectsInactivityOnceAndKeepsAfkLabelsOutOfProfileCommands() throws Exception {
        configure(utilities("afk-seconds", "30"));
        var commands = commands();
        commands.connected(alice);
        commands.connected(bob);
        commands.samplePlayers(null);
        idleMillis = 30_000;
        advance(30_000);
        commands.samplePlayers(null);
        commands.samplePlayers(null);
        assertEquals(1, addressed.stream().filter(text -> text.startsWith("Alice: You are AFK")).count());
        commands.execute(bob, "list", new String[0]);
        assertTrue(output.stream().anyMatch(text -> text.contains("Alice [AFK]")), output.toString());
        assertTrue(clicks.contains("Bob: /profile Alice"));
        commands.execute(bob, "profile", new String[]{"Alice"});
        assertTrue(output.contains("Players killed 2 · Mobs 7 · Deaths 3"), output.toString());
        assertTrue(output.contains("On foot 1001 m · Jumps 20"));
        commands.execute(alice, "afk", new String[]{"off"});
        commands.samplePlayers(null);
        assertTrue(!commands.away(alice.id()));
        configure(utilities("afk-seconds", "0"));
        advance(60_000);
        commands.samplePlayers(null);
        assertTrue(!commands.away(alice.id()));
        commands.execute(alice, "afk", new String[0]);
        advance(3000);
        commands.samplePlayers(null);
        assertTrue(commands.away(alice.id()));
        idleMillis = 50;
        commands.samplePlayers(null);
        assertTrue(!commands.away(alice.id()));
        commands.execute(alice, "afk", new String[]{"on"});
        commands.disconnected(alice);
        assertTrue(!commands.away(alice.id()));
    }

    @Test
    void proxyInputResetsAutomaticAfkUntilTheNextFullIdlePeriod() {
        var tracker = new AfkTracker(clock);
        ActivityCommands.Messages messages = (key, fallback, values) -> output.add(key);
        tracker.sample(alice.id(), 300_000, 300, messages);
        tracker.input(alice.id(), messages);
        advance(299_999);
        tracker.sample(alice.id(), 700_000, 300, messages);
        assertTrue(!tracker.away(alice.id()));
        advance(1);
        tracker.sample(alice.id(), 700_001, 300, messages);
        assertTrue(tracker.away(alice.id()));
        assertEquals(List.of("afk-on", "afk-off", "afk-on"), output);
    }

    @Test
    void aSavedHomeCalledBedTakesPrecedenceOverTheBedShortcut() throws Exception {
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"Bed"});
        commands.execute(alice, "home", new String[]{"bed"});
        commands.execute(alice, "home", new String[0]);
        assertEquals(List.of(position.get(), position.get()), teleports);

        commands.execute(alice, "delhome", new String[]{"bed"});
        commands.execute(alice, "home", new String[]{"bed"});
        assertEquals("Your bed is either unset, missing or blocked.", output.getLast());
    }

    @Test
    void sharedHomesFollowRenamesButNeverSurviveDeletionOrRevocation() throws Exception {
        configure(utilities("teleport.delay-seconds", "1"));
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"base"});
        commands.execute(alice, "sharehome", new String[]{"base", "Bob"});
        commands.execute(alice, "renamehome", new String[]{"base", "mine"});
        commands = commands();
        commands.execute(bob, "sharedhome", new String[]{"Alice", "mine"});
        advance(1100);
        assertEquals(1, teleports.size());
        commands.execute(bob, "sharedhome", new String[]{"Alice", "mine"});
        commands.execute(alice, "unsharehome", new String[]{"mine", "Bob"});
        advance(1100);
        assertEquals(1, teleports.size());
        commands.execute(alice, "sharehome", new String[]{"mine", "Bob"});
        commands.execute(alice, "delhome", new String[]{"mine"});
        commands.execute(alice, "sethome", new String[]{"mine"});
        commands.execute(bob, "sharedhome", new String[]{"Alice", "mine"});
        advance(1100);
        assertEquals(1, teleports.size());
    }

    @Test
    void groupHomeLimitsAndMembershipAreCheckedAtTheDestination() throws Exception {
        var commands = commands();
        UUID id = UUID.randomUUID();
        for (String home : List.of("base", "mine", "third")) {
            commands.groupHome(alice, new GroupHome(id, true, "sethome", home), () -> true);
        }
        assertTrue(output.getLast().contains("2 homes"));
        commands.groupHome(bob, new GroupHome(id, false, "delhome", "base"), () -> true);
        commands.groupHome(bob, new GroupHome(id, false, "home", "base"), () -> true);
        assertEquals(1, teleports.size());
        configure(utilities("group-home-limit", "3", "teleport.delay-seconds", "1"));
        commands.groupHome(alice, new GroupHome(id, true, "sethome", "third"), () -> true);
        var member = new java.util.concurrent.atomic.AtomicBoolean(true);
        commands.groupHome(bob, new GroupHome(id, false, "home", "third"), member::get);
        member.set(false);
        advance(1100);
        assertEquals(1, teleports.size());
    }

    @Test
    void warmupMovesThePlayerAfterTheDelayAndCooldownBlocksTheNextTeleport() throws Exception {
        configure(utilities("teleport.delay-seconds", "2", "teleport.cooldown-seconds", "30"));
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"base"});
        output.clear();

        commands.execute(alice, "home", new String[]{"base"});
        assertEquals(List.of("Teleporting in 2 second(s). Don't move."), output);
        advance(1_000);
        assertEquals(1, output.size());
        advance(1_000);
        advance(250);
        assertEquals("Teleported you to home base at 1.0, 64.0, 2.0 in world.", output.getLast());

        commands.execute(alice, "spawn", new String[0]);
        assertEquals("You must wait 30 more second(s) before teleporting again.", output.getLast());
        denied.remove("moonbase.bypass.teleport_cooldown");
        commands.execute(alice, "spawn", new String[0]);
        assertEquals("Teleporting in 2 second(s). Don't move.", output.getLast());
    }

    @Test
    void movingCancelsTheWarmupButJumpingInPlaceDoesNot() throws Exception {
        configure(utilities("teleport.delay-seconds", "3"));
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"base"});
        output.clear();

        commands.execute(alice, "home", new String[]{"base"});
        position.set(new UtilityCommands.Position("world", 1.2, 65, 2.1, 90, 10));
        advance(250);
        assertEquals(1, output.size());
        position.set(new UtilityCommands.Position("world", 3, 64, 2, 0, 0));
        advance(250);
        assertEquals("Teleport cancelled because you moved.", output.getLast());
        for (int tick = 0; tick < 20; tick++) {
            advance(250);
        }
        assertEquals(2, output.size());
    }

    @Test
    void velocityConfirmsItsOwnWarmup() throws Exception {
        configure(utilities("teleport.delay-seconds", "1"));
        var commands = commands();

        String reply = commands.teleportAction(alice, dev.tkkr.moonbase.link.BackendActions.Type.TRAVEL_START, "");
        String token = reply.split(" ")[0];
        assertEquals("1000", reply.split(" ")[1]);
        advance(1_000);
        assertEquals(null, commands.teleportAction(alice, dev.tkkr.moonbase.link.BackendActions.Type.TRAVEL_CHECK, "other"));
        assertEquals("", commands.teleportAction(alice, dev.tkkr.moonbase.link.BackendActions.Type.TRAVEL_CHECK, token));
        assertEquals(null, commands.teleportAction(alice, dev.tkkr.moonbase.link.BackendActions.Type.TRAVEL_CHECK, token));
    }

    @Test
    void fullbrightChecksAccessAndRestoresTheSavedChoiceAfterPermissionChanges() throws Exception {
        assertTrue(UtilityCommands.backendCommands(false).contains("fullbright"));
        assertTrue(UtilityCommands.PROXY_COMMANDS.contains("fullbright"));
        assertFalse(UtilityCommands.backendCommands(true).contains("fullbright"));
        var commands = commands();
        assertEquals(List.of("on", "off"), commands.suggestions(alice, "fullbright", List.of()));
        commands.connected(alice);
        commands.execute(alice, "fullbright", new String[]{"Bob"});
        denied.add("moonbase.command.fullbright");
        commands.execute(alice, "fullbright", new String[0]);
        assertTrue(brightness.isEmpty());
        assertEquals(List.of("Add on or off, or leave it out to toggle the current setting.",
                "You do not have permission to do that."), output);

        denied.clear();
        commands.execute(alice, "fullbright", new String[0]);
        commands.execute(alice, "fullbright", new String[]{"ON"});
        configure(utilities("disabled-commands", "afk"));
        denied.add("moonbase.command.fullbright");
        commands.samplePlayers(null);
        denied.clear();
        commands.samplePlayers(null);
        configure(utilities("disabled-commands", "fullbright"));
        commands.samplePlayers(null);
        assertEquals(List.of("Alice:true", "Alice:true", "Alice:false", "Alice:true", "Alice:false"), brightness);
    }

    @Test
    void fullbrightCommandAndPanelShareTheSameSettingAcrossRestarts() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = new StandaloneChat<>(platform(), link, directory, clock, ignored -> {}, commands::known, commands);
            denied.add("moonbase.command.fullbright");
            chat.execute(alice, "moonbase", new String[]{"settings"}, UtilityCommands.COMMANDS);
            assertFalse(clicks.contains("Alice: /moonbase settings fullbright on"));
            chat.execute(alice, "moonbase", new String[]{"settings", "fullbright", "on"}, UtilityCommands.COMMANDS);
            assertEquals("You do not have permission to do that.", output.getLast());
            denied.remove("moonbase.command.fullbright");
            commands.execute(alice, "fullbright", new String[0]);
            assertEquals("Fullbright enabled.", output.getLast());
            chat.execute(alice, "moonbase", new String[]{"settings"}, UtilityCommands.COMMANDS);
            assertTrue(clicks.contains("Alice: /moonbase settings fullbright off"));
            commands.disconnected(alice);
            chat.close();
            commands.close();

            var reopened = commands();
            var panel = new StandaloneChat<>(platform(), link, directory, clock, ignored -> {}, reopened::known, reopened);
            reopened.connected(alice);
            reopened.connected(bob);
            panel.execute(alice, "moonbase", new String[]{"settings", "fullbright", "off"}, UtilityCommands.COMMANDS);
            assertTrue(clicks.contains("Alice: /moonbase settings fullbright on"));
            panel.close();
            reopened.close();
            var last = commands();
            last.connected(alice);
            last.close();
            assertEquals(List.of("Alice:true", "Alice:true", "Alice:false"), brightness);
        }
    }

    @Test
    void linkedFullbrightAcceptsOnlyValidFlagsAndForgetsTheOldConnection() throws Exception {
        var commands = new UtilityCommands<>(platform(), settings::get, directory, true, clock, ignored -> {});
        denied.add("moonbase.command.fullbright"); // The proxy has already checked the permission.
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "011"));
        assertNull(commands.teleportAction(alice, Type.PREFERENCES, "0100"));
        assertNull(commands.teleportAction(alice, Type.PREFERENCES, "01x"));
        assertFalse(commands.receives(alice.id(), "deaths"));
        assertTrue(commands.receives(alice.id(), "advancements"));
        commands.samplePlayers((player, sample) -> {});
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "01"));
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "111"));
        commands.disconnected(alice);
        commands.connected(alice);
        commands.samplePlayers((player, sample) -> {});
        assertEquals(List.of("Alice:true", "Alice:true", "Alice:false", "Alice:true"), brightness);
    }

    @Test
    void linkedNoticeFlagsArePerPlayerAndMalformedActionsLeaveThemAlone() throws Exception {
        configure(utilities("preferences-off", "advancements"));
        var commands = commands();
        var type = dev.tkkr.moonbase.link.BackendActions.Type.PREFERENCES;
        assertEquals("", commands.teleportAction(alice, type, "01"));
        assertNull(commands.teleportAction(alice, type, "bad"));
        assertEquals(false, commands.receives(alice.id(), "deaths"));
        assertTrue(commands.receives(alice.id(), "advancements"));
        assertTrue(commands.receives(bob.id(), "deaths"));
        assertEquals(false, commands.receives(bob.id(), "advancements"));
        commands.disconnected(alice);
        assertTrue(commands.receives(alice.id(), "deaths"));
    }

    @Test
    void homeLimitsFollowTheHighestTierAPlayerHolds() throws Exception {
        configure(utilities("homes.default-limit", "1", "homes.limit.vip", "2", "homes.limit.staff", "5"));
        denied.add("moonbase.homes.vip");
        denied.add("moonbase.homes.staff");
        var commands = commands();

        commands.execute(alice, "sethome", new String[]{"one"});
        commands.execute(alice, "sethome", new String[]{"two"});
        assertEquals("You can only set 1 home(s). Remove one with /delhome or replace an existing one.", output.getLast());
        commands.execute(alice, "sethome", new String[]{"one"});
        assertEquals("Home one moved to 1.0, 64.0, 2.0 in world.", output.getLast());
        denied.remove("moonbase.homes.vip");
        commands.execute(alice, "sethome", new String[]{"two"});
        commands.execute(alice, "sethome", new String[]{"three"});
        assertEquals("You can only set 2 home(s). Remove one with /delhome or replace an existing one.", output.getLast());
        denied.remove("moonbase.homes.unlimited");
        commands.execute(alice, "sethome", new String[]{"three"});
        assertEquals("Home three set to your current location at 1.0, 64.0, 2.0 in world.", output.getLast());
    }

    @Test
    void disabledCommandsCoverTheirAliases() throws Exception {
        configure(utilities("disabled-commands", "god,near", "homes.bed-or-spawn-fallback", "false"));
        var commands = commands();

        commands.execute(alice, "tgm", new String[0]);
        commands.execute(alice, "nearby", new String[0]);
        commands.execute(alice, "home", new String[0]);

        assertEquals(List.of("That command is disabled on this server.", "That command is disabled on this server.",
                "You have not set a home. Use /sethome to set one."), output);
        assertTrue(settings.get().overrides("gamemode") == false && !settings.get().available("godmode"));
    }

    @Test
    void itemSpeedAndRepairLimitsAreEnforced() throws Exception {
        configure(utilities("max-item-amount", "16", "item-blacklist", "bedrock", "max-walk-speed", "4",
                "repair-enchanted", "false"));
        var commands = commands();

        commands.execute(alice, "item", new String[]{"diamond", "32"});
        commands.execute(alice, "give", new String[]{"Bob", "bedrock"});
        commands.execute(alice, "speed", new String[]{"5"});
        commands.execute(alice, "repair", new String[0]);
        denied.remove("moonbase.bypass.item_blacklist");
        commands.execute(alice, "item", new String[]{"bedrock"});

        assertEquals(List.of("You can only spawn up to 16 items at once.",
                "minecraft:bedrock cannot be spawned on this server.",
                "That speed is too high. The highest allowed is 4.",
                "Enchanted items cannot be repaired on this server.",
                "Giving 1 of minecraft:bedrock."), output);
    }

    @Test
    void motdAndRulesShowTheirConfiguredLines() throws Exception {
        configure(utilities("motd", "Hello <name>\nSecond line", "rules", "", "motd-on-join", "true"));
        var commands = commands();

        commands.execute(alice, "motd", new String[0]);
        commands.execute(alice, "rules", new String[0]);
        commands.connected(bob);

        assertEquals(List.of("Hello Alice", "Second line", "No rules have been configured.", "Hello Bob",
                "Second line"), output);
    }

    @Test
    void homePagesRespectPermissionsAndOnlyRunTravelAndNavigation() throws Exception {
        var commands = commands();
        denied.remove("moonbase.homes.unlimited");
        for (int index = 1; index <= 7; index++) {
            commands.execute(alice, "sethome", new String[]{"base" + index});
        }
        clicks.clear();
        commands.execute(alice, "homes", new String[]{"2"});
        assertEquals(List.of("Alice: /home base7", "Alice: /homes 1", "Alice: /sharehome", "Alice: /sharedhomes"), clicks);
        denied.add("moonbase.command.home");
        clicks.clear();
        commands.execute(alice, "homes", new String[0]);
        assertEquals(List.of("Alice: /homes 2", "Alice: /sharehome", "Alice: /sharedhomes"), clicks);
    }

    @Test
    void helpSendsEachLineOfItsTemplate() throws Exception {
        var commands = commands();

        commands.execute(alice, "help", new String[0]);

        assertEquals(UtilityCommands.HELP.split("\n").length, output.size());
        assertEquals("Basic commands", output.getFirst());
        assertTrue(output.contains("/msg <player> <message> Message a player"), output.toString());
        assertTrue(clicks.contains("Alice: /tpaccept") && clicks.contains("Alice: /mail read"), clicks.toString());

        output.clear();
        settings.set(new BackendSettings("", true, Map.of("help", "Hi <name>\nSecond")));
        commands.execute(alice, "help", new String[0]);
        assertEquals(List.of("Hi Alice", "Second"), output);
    }

    @Test
    void binOpensTheWastebin() throws Exception {
        var commands = commands();

        commands.execute(alice, "bin", new String[0]);

        assertEquals(List.of("wastebin"), gameplay);
        assertEquals("wastebin", UtilityCommands.canonical("bin"));
    }

    @Test
    void togglesDescribeTheirOwnSetting() throws Exception {
        var commands = commands();

        commands.execute(alice, "tptoggle", new String[]{"off"});
        commands.execute(alice, "tpauto", new String[]{"on"});

        assertEquals(List.of("You will no longer receive teleport requests.",
                "You are now automatically approving teleport requests."), output);
    }

    @Test
    void changedSettingsReportTheNewValue() throws Exception {
        var commands = commands();

        commands.execute(alice, "speed", new String[]{"5"});
        commands.execute(alice, "gamemode", new String[]{"c"});

        assertEquals(List.of("Set walking speed to 5 for Alice.",
                "Set game mode to creative for Alice."), output);
    }

    @Test
    void teleportsAndSavedLocationsNameTheirCoordinates() throws Exception {
        var commands = commands();

        commands.execute(alice, "sethome", new String[]{"base"});
        position.set(new UtilityCommands.Position("world", 5, 70, 6, 0, 0));
        commands.execute(alice, "sethome", new String[]{"base"});
        commands.execute(alice, "tppos", new String[]{"10", "64", "-3"});

        assertEquals(List.of("Home base set to your current location at 1.0, 64.0, 2.0 in world.",
                "Home base moved to 5.0, 70.0, 6.0 in world.",
                "Teleported you to 10.0, 64.0, -3.0 in world."), output);
    }

    @Test
    void eachUtilityHasItsOwnResult() throws Exception {
        var commands = commands();

        commands.execute(alice, "item", new String[]{"diamond", "3"});
        commands.execute(alice, "heal", new String[0]);

        assertEquals(List.of("Giving 3 of minecraft:diamond.", "You have been healed."), output);
    }

    @Test
    void requestCooldownIsSharedAcrossCommandsAndSurvivesCancellation() throws Exception {
        denied.add(TeleportRequests.BYPASS);
        configure(utilities("teleport.request-cooldown-seconds", "3"));
        var commands = commands();
        commands.execute(alice, "tpa", new String[]{"Bob"});
        commands.execute(alice, "tpacancel", new String[]{"Bob"});
        advance(1999);
        commands.execute(alice, "tpahere", new String[]{"Bob"});
        assertEquals("You must wait 2 more second(s) before sending another teleport request.", output.getLast());
        advance(1001);
        commands.execute(alice, "tpaall", new String[0]);
        assertEquals("Teleport request sent to all players...", output.getLast());
        commands.execute(alice, "tpa", new String[]{"Bob"});
        assertEquals("You must wait 3 more second(s) before sending another teleport request.", output.getLast());
        denied.remove(TeleportRequests.BYPASS);
        commands.execute(alice, "tpa", new String[]{"Bob"});
        assertEquals("This request will timeout after 60 seconds.", output.getLast());
    }

    @Test
    void teleportRequestsAskTheRecipientFirst() throws Exception {
        var commands = commands();

        commands.execute(alice, "tpa", new String[]{"Bob"});
        commands.execute(bob, "tpaccept", new String[0]);

        assertEquals(List.of("Alice: Request sent to Bob.", "Alice: To cancel this request, type /tpacancel.",
                "Bob: Alice has requested to teleport to you.", "Bob: To teleport, type /tpaccept.",
                "Bob: To deny this request, type /tpdeny.", "Bob: This request will timeout after 60 seconds.",
                "Bob: Teleport request accepted.", "Alice: Bob accepted your teleport request.",
                "Alice: Teleported you to Bob."), addressed);
        assertEquals(List.of("Alice: /tpacancel Bob", "Bob: /tpaccept Alice", "Bob: /tpdeny Alice"), clicks);
    }

    @Test
    void aTeleportRequestCannotFollowAPlayerIntoVanish() throws Exception {
        configure(utilities("teleport.delay-seconds", "1"));
        denied.add(UtilityCommands.VANISH_SEE);
        var commands = commands();

        commands.execute(alice, "tpa", new String[]{"Bob"});
        commands.execute(bob, "tpaccept", new String[0]);
        vanished.add(bob);
        advance(1_000);
        assertTrue(teleports.isEmpty());
        assertEquals("That player is not online or cannot be targeted.", output.getLast());

        vanished.clear();
        commands.execute(bob, "tpahere", new String[]{"Alice"});
        vanished.add(bob);
        commands.execute(alice, "tpaccept", new String[]{"Bob"});
        assertEquals("You do not have a pending request.", output.getLast());
        advance(1_000);
        assertTrue(teleports.isEmpty());
    }

    @Test
    void anUnsafeHomeLandsAtTheNearestSafeSpot() throws Exception {
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"base"});
        output.clear();
        unsafe.add(position.get());
        denied.add("ability.fly");
        nearest.set(new UtilityCommands.Position("world", 2, 66, 2, 0, 0));

        commands.execute(alice, "home", new String[]{"base"});

        assertEquals(List.of(nearest.get()), teleports);
        assertEquals(List.of("Teleported you to home base at 2.0, 66.0, 2.0 in world.",
                "Your destination was not safe, so you landed at the nearest safe spot instead."), output);
    }

    @Test
    void anUnsafeHomeWithNowhereToLandIsRefused() throws Exception {
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"base"});
        output.clear();
        unsafe.add(position.get());

        commands.execute(alice, "home", new String[]{"base"});

        assertEquals(List.of(), teleports);
        assertEquals(List.of("That destination is not safe, and there is no safe place to land near it."), output);
    }

    @Test
    void aPlayerWhoMayFlyHoversOverALongFallInsteadOfMoving() throws Exception {
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"base"});
        output.clear();
        var home = position.get();
        unsupported.add(home);

        commands.execute(alice, "home", new String[]{"base"});

        assertEquals(List.of(home), teleports);
        assertEquals(List.of("hover"), gameplay);
        assertEquals(List.of("Teleported you to home base at 1.0, 64.0, 2.0 in world."), output);
    }

    @Test
    void safeLandingCanBeTurnedOff() throws Exception {
        configure(utilities("teleport.safe-landing", "false"));
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"base"});
        unsafe.add(position.get());

        commands.execute(alice, "home", new String[]{"base"});

        assertEquals(List.of(position.get()), teleports);
    }

    @Test
    void anUnsafeTeleportRequestTellsBothPlayers() throws Exception {
        var commands = commands();
        unsafe.add(position.get());

        commands.execute(alice, "tpa", new String[]{"Bob"});
        commands.execute(bob, "tpaccept", new String[0]);

        assertEquals(List.of(), teleports);
        assertTrue(addressed.contains(
                "Alice: That destination is not safe, and there is no safe place to land near it."), addressed::toString);
        assertTrue(addressed.contains(
                "Bob: Alice could not teleport to you because there is no safe place to land near you."),
                addressed::toString);
    }

    @Test
    void sendingAnotherPlayerToAnUnsafeWarpTellsTheSender() throws Exception {
        var commands = commands();
        commands.execute(alice, "setwarp", new String[]{"spot"});
        output.clear();
        unsafe.add(position.get());

        commands.execute(alice, "warp", new String[]{"spot", "Bob"});

        assertEquals(List.of(), teleports);
        assertEquals(List.of("There is no safe place for Bob to land at that destination."), output);
    }

    @Test
    void suicideKillsThePlayerUnlessTheyCannotDie() throws Exception {
        var commands = commands();

        commands.execute(alice, "suicide", new String[0]);
        denied.add("gameplay.suicide");
        commands.execute(alice, "suicide", new String[0]);

        assertEquals(List.of("suicide", "suicide"), gameplay);
        assertEquals(List.of("You took your own life.", "You cannot die right now."), output);
    }

    @Test
    void powerToolsPersistByPlayerAndItemAndRecheckPermissionOnUse() throws Exception {
        assertTrue(UtilityCommands.backendCommands(false).containsAll(List.of("powertool", "pt")));
        assertFalse(UtilityCommands.backendCommands(true).contains("pt"));
        assertEquals(CommandSyntax.slots("powertool"), CommandSyntax.slots("pt"));
        var commands = commands();
        commands.execute(alice, "pt", new String[]{"/msg", "Bob", "hello"});
        commands.execute(alice, "powertool", new String[]{"l:"});
        assertEquals("minecraft:stick runs /msg Bob hello.", output.getLast());
        var ran = new ArrayList<String>();
        var relayed = new ArrayList<String>();
        assertFalse(commands.usePowerTool(bob, ran::add, relayed::add));
        assertTrue(commands.usePowerTool(alice, ran::add, relayed::add));
        assertTrue(commands.usePowerTool(alice, ran::add, relayed::add));
        assertEquals(List.of("msg Bob hello"), ran);
        assertTrue(relayed.isEmpty());

        commands.execute(alice, "pt", new String[]{"kittycannon"});
        commands.execute(alice, "pt", new String[]{"/moonbase:pt", "ping"});
        var reopened = commands();
        denied.add("moonbase.command.powertool");
        assertFalse(reopened.usePowerTool(alice, ran::add, relayed::add));
        denied.remove("moonbase.command.powertool");
        configure(utilities("disabled-commands", "powertool"));
        assertFalse(reopened.usePowerTool(alice, ran::add, relayed::add));
        configure(utilities());
        assertTrue(reopened.usePowerTool(alice, ran::add, relayed::add));
        assertEquals(List.of("msg Bob hello", "kittycannon"), ran);
        reopened.execute(alice, "pt", new String[0]);
        assertFalse(commands().usePowerTool(alice, ran::add, relayed::add));
    }

    @Test
    void powerToolTogglePausesOnlyThisPlayerAndSurvivesReopening() throws Exception {
        for (String alias : List.of("powertooltoggle", "ptt")) {
            assertTrue(UtilityCommands.backendCommands(false).contains(alias));
            assertTrue(UtilityCommands.PROXY_COMMANDS.contains(alias));
            assertFalse(UtilityCommands.backendCommands(true).contains(alias));
            assertTrue(CommandSyntax.slots(alias).isEmpty());
        }
        var commands = commands();
        var ran = new ArrayList<String>();
        var relayed = new ArrayList<String>();
        commands.execute(alice, "pt", new String[]{"kittycannon"});
        commands.execute(bob, "pt", new String[]{"ping"});
        commands.execute(alice, "ptt", new String[0]);
        assertEquals("Power tools disabled. Your bindings are saved.", output.getLast());
        assertFalse(commands.usePowerTool(alice, ran::add, relayed::add));
        assertTrue(commands.usePowerTool(bob, ran::add, relayed::add));
        commands.execute(alice, "pt", new String[]{"l:"});
        assertEquals("minecraft:stick runs /kittycannon.", output.getLast());

        var reopened = commands();
        assertFalse(reopened.usePowerTool(alice, ran::add, relayed::add));
        denied.add("moonbase.command.powertooltoggle");
        reopened.execute(alice, "ptt", new String[0]);
        assertEquals("You do not have permission to do that.", output.getLast());
        assertFalse(reopened.usePowerTool(alice, ran::add, relayed::add));
        denied.remove("moonbase.command.powertooltoggle");
        reopened.execute(alice, "powertooltoggle", new String[0]);
        assertEquals("Power tools enabled.", output.getLast());
        assertTrue(commands().usePowerTool(alice, ran::add, relayed::add));
        assertEquals(List.of("ping", "kittycannon"), ran);
        assertTrue(relayed.isEmpty());
    }

    @Test
    void editingToolsWhilePausedDoesNotActivateAnyItem() throws Exception {
        var tools = new PowerTools(directory);
        ActivityCommands.Messages messages = (key, fallback, values) -> output.add(key);
        tools.edit(alice.id(), "minecraft:stick", "ping", messages);
        tools.toggle(alice.id(), messages);
        tools.edit(alice.id(), "mod:wand", "kittycannon", messages);
        assertEquals("powertool-bound-paused", output.getLast());
        tools.edit(bob.id(), "mod:wand", "ping", messages);
        var reopened = new PowerTools(directory);
        assertTrue(reopened.activeForPlayer(alice.id()).isEmpty());
        reopened.toggle(alice.id(), messages);
        assertEquals(Map.of("minecraft:stick", "ping", "mod:wand", "kittycannon"), reopened.activeForPlayer(alice.id()));
    }

    @Test
    void clearingAllToolsIncludesOtherItemsButKeepsOtherPlayersBindings() throws Exception {
        var tools = new PowerTools(directory);
        ActivityCommands.Messages messages = (key, fallback, values) -> output.add(key);
        tools.edit(alice.id(), "minecraft:air", "ping", messages);
        assertEquals("powertool-air", output.getLast());
        tools.edit(alice.id(), "minecraft:stick", "ping", messages);
        tools.edit(alice.id(), "mod:wand", "kittycannon", messages);
        tools.edit(bob.id(), "mod:wand", "ping", messages);
        assertEquals(2, tools.forPlayer(alice.id()).size());
        tools.edit(alice.id(), null, "d:", messages);
        var reopened = new PowerTools(directory);
        assertTrue(reopened.forPlayer(alice.id()).isEmpty());
        assertEquals(Map.of("mod:wand", "ping"), reopened.forPlayer(bob.id()));
    }

    @Test
    void linkedPowerToolsOnlyRelayBoundItemIdsForThisSession() throws Exception {
        var linked = new UtilityCommands<>(platform(), settings::get, directory, true, clock, ignored -> {});
        var ran = new ArrayList<String>();
        var relayed = new ArrayList<String>();
        assertEquals("minecraft:stick", linked.teleportAction(alice, Type.HELD_ITEM, ""));
        assertNull(linked.teleportAction(alice, Type.POWERTOOL_ITEMS, "not an item"));
        assertEquals("", linked.teleportAction(alice, Type.POWERTOOL_ITEMS, "minecraft:stone"));
        assertFalse(linked.usePowerTool(alice, ran::add, relayed::add));
        assertEquals("", linked.teleportAction(alice, Type.POWERTOOL_ITEMS, "minecraft:stick,mod:wand"));
        assertTrue(linked.usePowerTool(alice, ran::add, relayed::add));
        assertTrue(ran.isEmpty());
        assertEquals(List.of("minecraft:stick"), relayed);
        assertEquals("", linked.teleportAction(alice, Type.POWERTOOL_ITEMS, ""));
        assertFalse(linked.usePowerTool(alice, ran::add, relayed::add));
        assertEquals("", linked.teleportAction(alice, Type.POWERTOOL_ITEMS, "minecraft:stick"));
        now.addAndGet(250);
        assertTrue(linked.usePowerTool(alice, ran::add, relayed::add));
        assertEquals(List.of("minecraft:stick", "minecraft:stick"), relayed);
        linked.disconnected(alice);
        assertFalse(linked.usePowerTool(alice, ran::add, relayed::add));
    }

    @Test
    void kittycannonIsAPermissionCheckedBackendCommandWithNoArguments() throws Exception {
        assertTrue(UtilityCommands.backendCommands(true).contains("kittycannon"));
        assertTrue(UtilityCommands.backendCommands(false).contains("kittycannon"));
        assertTrue(CommandSyntax.slots("kittycannon").isEmpty());
        var commands = commands();
        commands.execute(alice, "kittycannon", new String[0]);
        denied.add("gameplay.kittycannon");
        commands.execute(alice, "kittycannon", new String[0]);
        denied.add("moonbase.command.kittycannon");
        commands.execute(alice, "kittycannon", new String[0]);

        assertEquals(List.of("kittycannon", "kittycannon"), gameplay);
        assertEquals(List.of("Could not launch a kitten here.", "You do not have permission to do that."), output);
    }

    @Test
    void lightningStrikesTheBlockInSightOrTargetedPlayers() throws Exception {
        var commands = commands();

        commands.execute(alice, "lightning", new String[0]);
        denied.add("gameplay.lightning-sight");
        commands.execute(alice, "smite", new String[0]);
        commands.execute(alice, "smite", new String[]{"bo", "5"});
        addressed.clear();
        commands.execute(alice, "thor", new String[]{"bo"});
        commands.execute(alice, "strike", new String[]{"*"});

        assertEquals(List.of("lightning-sight", "lightning-sight", "lightning", "lightning", "lightning"), gameplay);
        assertEquals(List.of("There is no block in your line of sight to strike.",
                "Usage: /lightning [player]"), output.subList(0, 2));
        assertEquals(List.of("Bob: You have been smitten.", "Alice: Struck Bob with lightning.",
                "Bob: You have been smitten.", "Alice: Struck 2 players with lightning."), addressed);
    }

    @Test
    void shortAliasesImplyTheirArgument() throws Exception {
        var commands = commands();

        commands.execute(alice, "gmc", new String[0]);
        commands.execute(alice, "gmt", new String[0]);
        commands.execute(alice, "fix", new String[0]);

        assertEquals(List.of("Set game mode to creative for Alice.",
                "Set game mode to creative for Alice.",
                "You have successfully repaired your: minecraft:stick."), output);
        assertEquals("clearinventory", UtilityCommands.canonical("clear"));
        assertEquals("list", UtilityCommands.canonical("who"));
    }

    @Test
    void suggestionsFollowTheArgumentBeingTyped() throws Exception {
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"base"});

        assertEquals(List.of("Alice", "Bob", "*"), commands.suggestions(alice, "god", List.of()));
        assertEquals(List.of("survival", "creative", "adventure", "spectator"),
                commands.suggestions(alice, "gamemode", List.of()));
        assertEquals(List.of("Alice", "Bob", "*"), commands.suggestions(alice, "gmc", List.of()));
        assertEquals(List.of("clear", "rain", "thunder"), commands.suggestions(alice, "weather", List.of()));
        assertEquals(List.of(), commands.suggestions(alice, "weather", List.of("rain")));
        assertEquals(List.of("base"), commands.suggestions(alice, "home", List.of()));
        assertEquals(List.of("Alice", "Bob", "*"), commands.suggestions(alice, "exp", List.of("give")));
        assertEquals(List.of(), commands.suggestions(alice, "exp", List.of("show", "Bob")));
        assertEquals(List.of("Alice", "Bob"), commands.suggestions(alice, "msg", List.of()));
        assertEquals(List.of(), commands.suggestions(alice, "msg", List.of("Bob", "hello")));

        denied.add("moonbase.command.heal.others");
        assertEquals(List.of(), commands.suggestions(alice, "heal", List.of()));
    }

    @Test
    void channelWildcardSuggestionsCheckChannelPermissionsEvenUnderTheRoot() throws Exception {
        var commands = commands();
        denied.add("moonbase.command.channel.all");
        assertEquals(List.of("Alice", "Bob"), commands.suggestions(alice, "ch", List.of("global")));
        denied.remove("moonbase.command.channel.all");
        denied.add("moonbase.command.moonbase.others");
        assertEquals(List.of("Alice", "Bob", "*"), commands.suggestions(alice, "channel", List.of("global")));
        assertEquals(List.of("Alice", "Bob", "*"), commands.suggestions(alice, "moonbase", List.of("channel", "g")));
        denied.add("moonbase.command.channel.others");
        assertEquals(List.of(), commands.suggestions(alice, "moonbase", List.of("channel", "g")));
    }

    @Test
    void syntaxNamesEachArgument() {
        assertEquals(List.of("player"), CommandSyntax.slots("god").stream().map(CommandSyntax.Slot::name).toList());
        assertEquals(List.of("type", "seconds"),
                CommandSyntax.slots("weather").stream().map(CommandSyntax.Slot::name).toList());
        assertEquals(List.of("seconds"), CommandSyntax.slots("sun").stream().map(CommandSyntax.Slot::name).toList());
        assertEquals(List.of(), CommandSyntax.slots("hat"));
        assertEquals(CommandSyntax.Kind.ITEM, CommandSyntax.slot("give", List.of("Bob")).kind());
        assertEquals(CommandSyntax.Kind.WORLD, CommandSyntax.slot("tppos", List.of("1", "2", "3")).kind());
        assertEquals(CommandSyntax.Kind.PLAYER, CommandSyntax.slot("tp", List.of("Bob")).kind());
        assertEquals("y", CommandSyntax.slot("tp", List.of("10")).name());
    }

    @Test
    void subcommandsDescribeTheirOwnArguments() {
        assertEquals(List.of("read", "send", "clear"), List.copyOf(CommandSyntax.branches("mail").keySet()));
        assertEquals(List.of(), CommandSyntax.slots("mail"));
        assertEquals(CommandSyntax.Kind.PLAYER, CommandSyntax.slot("mail", List.of("send")).kind());
        assertEquals(CommandSyntax.Kind.TEXT, CommandSyntax.slot("mail", List.of("send", "Bob", "hi")).kind());
        assertEquals(List.of("all", "read"), CommandSyntax.slot("mail", List.of("clear")).choices());
        assertNull(CommandSyntax.slot("mail", List.of("clear", "all")));
        assertEquals(CommandSyntax.Kind.TEXT, CommandSyntax.slot("lore", List.of("set", "1", "a")).kind());
        assertNull(CommandSyntax.slot("itemlore", List.of("clear")));
        assertEquals(CommandSyntax.Kind.GROUP, CommandSyntax.slot("party", List.of("join")).kind());

        assertEquals("group", CommandSyntax.subcommands("moonbase").get("group"));
        assertEquals(CommandSyntax.Kind.GROUP, CommandSyntax.slot("moonbase", List.of("group", "accept")).kind());
        assertEquals(CommandSyntax.Kind.CHANNEL, CommandSyntax.slot("moonbase", List.of("channel")).kind());
        assertNull(CommandSyntax.slot("moonbase", List.of("reload")));
        assertNull(CommandSyntax.slot("moonbase", List.of("unknown")));

        assertEquals("serverbroadcast", CommandSyntax.command("sbc"));
        assertEquals(CommandSyntax.Kind.TEXT, CommandSyntax.slot("sbcast", List.of("lobby")).kind());
        assertEquals(List.of("local", "global"), CommandSyntax.slot("clearchat", List.of()).choices());
    }

    @Test
    void targetsReachOtherPlayersByPrefixAndWildcard() throws Exception {
        var commands = commands();

        commands.execute(alice, "heal", new String[]{"bo"});
        commands.execute(alice, "gamemode", new String[]{"creative", "@s"});
        addressed.clear();
        commands.execute(alice, "feed", new String[]{"*"});

        assertEquals(List.of("You have been healed.", "Healed Bob.",
                "Set game mode to creative for Alice."), output.subList(0, 3));
        assertEquals(List.of("Bob: Your appetite was sated.", "Alice: You satiated the appetite of 2 players."),
                addressed);

        addressed.clear();
        commands.execute(alice, "feed", new String[]{"**"});
        assertEquals(List.of("Alice: That player is not online or cannot be targeted."), addressed);

        addressed.clear();
        commands.execute(alice, "clearinventory", new String[]{"*"});
        commands.execute(alice, "clearinventory", new String[]{"bo"});
        commands.execute(alice, "clearinventory", new String[]{"@s"});
        assertEquals(List.of("Bob: Your inventory was cleared.",
                "Alice: Cleared all inventory items from 2 players.",
                "Bob: Your inventory was cleared.",
                "Alice: Cleared all inventory items from Bob.",
                "Alice: Cleared all inventory items from Alice."), addressed);

        addressed.clear();
        commands.execute(alice, "gamemode", new String[]{"creative", "bo"});
        commands.execute(alice, "extinguish", new String[]{"bo"});
        assertEquals(List.of("Bob: Your game mode was set to creative.",
                "Alice: Set game mode to creative for Bob.",
                "Bob: You were extinguished.", "Alice: You extinguished Bob."), addressed);
    }

    @Test
    void pingReportsAnotherPlayersLatencyOnlyWithPermission() throws Exception {
        var commands = commands();
        commands.execute(alice, "ping", new String[0]);
        commands.execute(alice, "ping", new String[]{"bo"});
        commands.execute(alice, "pong", new String[]{"@s"});
        commands.execute(alice, "ping", new String[]{"Carol"});
        denied.add("moonbase.command.ping.others");
        commands.execute(alice, "ping", new String[]{"Bob"});
        assertEquals(List.of("Pong! Your latency is 20 ms.", "Bob's latency is 85 ms.", "Pong! Your latency is 20 ms.",
                "That player is not online or cannot be targeted.", "You do not have permission to do that."), output);
        assertEquals(List.of("player"), CommandSyntax.slots("ping").stream().map(CommandSyntax.Slot::name).toList());
    }

    @Test
    void offlineTeleportUsesFrozenPublicPositionAndKeepsPrivateLogoutSeparate() throws Exception {
        var commands = commands();
        denied.add(UtilityCommands.VANISH_SEE);
        commands.connected(bob);
        var visible = position.get();
        commands.execute(bob, "vanish", new String[]{"on"});
        var secret = new UtilityCommands.Position("world", 999, 70, 999, 0, 0);
        position.set(secret);
        commands.beforeVanish(bob);
        commands.execute(alice, "tpoffline", new String[]{"Bob"});
        commands.execute(alice, "tp", new String[]{"Bob"});
        assertEquals(List.of(visible, visible), teleports);
        commands.disconnected(bob);
        var stored = new LogoutPositions(directory.resolve("logout-positions"));
        assertEquals(visible, stored.publicPosition(bob.id(), false));
        assertEquals(secret, stored.read(bob.id()));
        assertEquals(visible, stored.publicPosition(bob.id(), true));
        stored.write(alice.id(), secret, true);
        assertEquals(null, stored.publicPosition(alice.id(), true));
        java.nio.file.Files.writeString(directory.resolve("logout-positions").resolve(alice.id().toString()), secret.encode());
        assertEquals(null, stored.publicPosition(alice.id(), false));
        assertEquals(secret, stored.publicPosition(alice.id(), true));
    }

    @Test
    void damagedLogoutPositionsNeverSubstitutePrivateCoordinates() throws Exception {
        var stored = new LogoutPositions(directory);
        Path file = directory.resolve(alice.id().toString());
        java.nio.file.Files.writeString(file, "");
        assertNull(stored.read(alice.id()));
        assertNull(stored.publicPosition(alice.id(), true));
        java.nio.file.Files.writeString(file, position.get().encode() + "\nbroken");
        assertEquals(position.get(), stored.read(alice.id()));
        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                () -> stored.publicPosition(alice.id(), true));
    }

    @Test
    void vanishAcceptsOnAndOffAndLeavesAMatchingStateAlone() throws Exception {
        var commands = commands();
        commands.execute(alice, "vanish", new String[]{"on"});
        commands.execute(alice, "v", new String[]{"ON"});
        assertEquals(1, vanishChanges);
        assertTrue(vanished.contains(alice));
        commands.execute(alice, "vanish", new String[]{"off"});
        commands.execute(alice, "vanish", new String[]{"off"});
        assertEquals(2, vanishChanges);
        commands.execute(alice, "vanish", new String[0]);
        commands.execute(alice, "vanish", new String[]{"maybe"});
        commands.execute(alice, "vanish", new String[]{"on", "now"});
        assertEquals(3, vanishChanges);
        assertTrue(vanished.contains(alice));
        assertEquals(List.of("You are now invisible to other players.", "You are now invisible to other players.",
                "You are no longer invisible to other players.", "You are no longer invisible to other players.",
                "You are now invisible to other players.", "Usage: /vanish [on|off]", "Usage: /vanish [on|off]"),
                output);
        assertEquals(java.util.Collections.nCopies(2, "on|off"), List.of(
                CommandSyntax.slot("vanish", List.of()).name(), CommandSyntax.slots("v").getFirst().name()));
    }

    private UtilityCommands<Player> commands() throws Exception {
        return new UtilityCommands<>(platform(), settings::get, directory, false, clock, ignored -> {});
    }

    @SuppressWarnings("unchecked")
    private UtilityCommands.Platform<Player> platform() {
        return (UtilityCommands.Platform<Player>) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{UtilityCommands.Platform.class}, (ignored, method, args) -> switch (method.getName()) {
                    case "id" -> ((Player) args[0]).id();
                    case "name" -> ((Player) args[0]).name();
                    case "find" -> List.of(alice, bob).stream().filter(player -> args[0].equals(player.id())
                            || args[0] instanceof String name && name.equalsIgnoreCase(player.name())).findFirst().orElse(null);
                    case "players" -> List.of(alice, bob);
                    case "idleMillis" -> args[0] == alice ? idleMillis : 0L;
                    case "stats" -> new PlayerStats(3, 2, 7, 1001, 20);
                    case "canSee" -> args[0] == args[1] || !vanished.contains(args[1])
                            || !denied.contains(UtilityCommands.VANISH_SEE);
                    case "ping" -> args[0] == alice ? 20 : 85;
                    case "allowed" -> !denied.contains((String) args[1]);
                    case "operation" -> true;
                    case "teleport" -> teleports.add((UtilityCommands.Position) args[1]);
                    case "fullbright" -> {
                        brightness.add(((Player) args[0]).name() + ":" + args[1]);
                        yield null;
                    }
                    case "gameplay" -> {
                        gameplay.add((String) args[1]);
                        yield !denied.contains("gameplay." + args[1]);
                    }
                    case "ability" -> !denied.contains("ability." + args[1]);
                    case "vanished", "concealed" -> vanished.contains((Player) args[0]);
                    case "vanish" -> {
                        vanishChanges++;
                        yield vanished.add((Player) args[0]) || !vanished.remove((Player) args[0]);
                    }
                    case "safe" -> !unsafe.contains(args[1])
                            && !((boolean) args[2] && unsupported.contains(args[1]));
                    case "nearestSafe" -> nearest.get();
                    case "schedule" -> {
                        scheduled.add((Runnable) args[1]);
                        yield null;
                    }
                    case "position" -> position.get();
                    case "world", "spawn" -> position.get();
                    case "bed" -> null;
                    case "itemId" -> ((String) args[1]).isEmpty() ? "minecraft:stick" : "minecraft:" + args[1];
                    case "current" -> switch ((String) args[1]) {
                        case "gamemode" -> "survival";
                        case "enchanted" -> "true";
                        default -> null;
                    };
                    case "message" -> {
                        String text = ClickArguments.inline((String) args[2], (Map<String, String>) args[3]);
                        var click = java.util.regex.Pattern.compile("<click:run_command:\"?([^\"<>]*)\"?>").matcher(text);
                        while (click.find()) {
                            clicks.add(((Player) args[0]).name() + ": " + click.group(1));
                        }
                        text = text.replaceAll("<(click|hover):(\"[^\"]*\"|[^<>\"])*>|</(click|hover)>", "")
                                .replaceAll("</?(green|yellow|red|gray|white)>", "");
                        for (var value : ((Map<String, String>) args[3]).entrySet()) {
                            text = text.replace("<" + value.getKey() + ">", value.getValue());
                        }
                        output.add(text);
                        addressed.add(((Player) args[0]).name() + ": " + text);
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
