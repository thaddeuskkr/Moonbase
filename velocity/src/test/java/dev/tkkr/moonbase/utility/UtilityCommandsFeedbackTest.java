package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.link.BackendSettings;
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
    private final java.util.Set<Player> vanished = new java.util.HashSet<>();
    private int vanishChanges;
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
                    case "canSee" -> true;
                    case "ping" -> args[0] == alice ? 20 : 85;
                    case "allowed" -> !denied.contains((String) args[1]);
                    case "operation" -> true;
                    case "teleport" -> teleports.add((UtilityCommands.Position) args[1]);
                    case "gameplay" -> {
                        gameplay.add((String) args[1]);
                        yield !denied.contains("gameplay." + args[1]);
                    }
                    case "ability" -> !denied.contains("ability." + args[1]);
                    case "vanished" -> vanished.contains((Player) args[0]);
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
