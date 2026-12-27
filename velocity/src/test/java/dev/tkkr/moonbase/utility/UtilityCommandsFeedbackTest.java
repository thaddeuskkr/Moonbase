package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.MutableClock;
import dev.tkkr.moonbase.format.SignFormatting;
import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.RequestAudience;
import dev.tkkr.moonbase.link.BackendActions.Type;
import dev.tkkr.moonbase.link.BackendSettings;
import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.utility.UtilityCommands.Movement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UtilityCommandsFeedbackTest {
    private record Player(UUID id, String name) {
    }

    @TempDir Path directory;
    private final Player alice = new Player(UUID.randomUUID(), "Alice");
    private final Player bob = new Player(UUID.randomUUID(), "Bob");
    private final List<Player> online = new ArrayList<>(List.of(alice, bob));
    private final List<String> output = new ArrayList<>();
    private final List<String> addressed = new ArrayList<>();
    private final List<String> clicks = new ArrayList<>();
    private final List<String> landingNotices = new ArrayList<>();
    private final AtomicReference<UtilityCommands.Position> position =
            new AtomicReference<>(new UtilityCommands.Position("world", 1, 64, 2, 0, 0));
    private final AtomicReference<UtilityCommands.Position> bed = new AtomicReference<>();
    private final AtomicReference<BackendSettings> settings = new AtomicReference<>(new BackendSettings("", true, Map.of()));
    private final java.util.Set<String> denied = new java.util.HashSet<>(java.util.Set.of(
            "moonbase.bypass.teleport_delay", "moonbase.bypass.teleport_cooldown", "moonbase.bypass.item_blacklist",
            "moonbase.homes.unlimited", Gameplay.COMBAT_BYPASS));
    private final List<Runnable> scheduled = new ArrayList<>();
    /** Destinations nobody can stand at, and ones a falling player would not survive. */
    private final java.util.Set<UtilityCommands.Position> unsafe = new java.util.HashSet<>();
    private final java.util.Set<UtilityCommands.Position> unsupported = new java.util.HashSet<>();
    private final AtomicReference<UtilityCommands.Position> nearest = new AtomicReference<>();
    private final List<UtilityCommands.Position> teleports = new ArrayList<>();
    private final List<String> gameplay = new ArrayList<>();
    private final List<String> dialogs = new ArrayList<>();
    private SignEditor.Target signTarget;
    private int closedDialogs;
    private final Map<String, Alert.Frame> bars = new java.util.LinkedHashMap<>();
    private final List<String> actionBars = new ArrayList<>();
    private final List<Gameplay.Gear> gear = new ArrayList<>();
    private final List<Gameplay> environments = new ArrayList<>();
    private final List<String> brightness = new ArrayList<>();
    private final java.util.Set<Player> vanished = new java.util.HashSet<>();
    private int vanishChanges;
    private final List<String> sleepChanges = new ArrayList<>();
    private long idleMillis;
    private Movement movement = Movement.NONE;
    private final MutableClock clock = new MutableClock(Instant.ofEpochMilli(1_000_000));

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
        clock.advance(Duration.ofMillis(millis));
        var due = new ArrayList<>(scheduled);
        scheduled.clear();
        due.forEach(Runnable::run);
    }

    @Test
    void signSelectsTheSightTargetAndOnlyArmsTheNextClickOnAMiss() throws Exception {
        var commands = commands();
        var target = new SignEditor.Target(List.of("Harbor", "", "", ""),
                i -> commands.signs.formatting(alice).spans(i == 0 ? "&aHarbor" : ""), ignored -> true);
        commands.execute(alice, "sign", new String[0]);
        assertTrue(output.getLast().contains("Right-click"));
        signTarget = target;
        commands.execute(alice, "sign", new String[0]);
        assertEquals(1, output.size());
        assertTrue(dialogs.getLast().contains("Harbor"));
        assertFalse(commands.signs.open(alice, target));

        signTarget = SignEditor.Target.BLOCKED;
        commands.execute(alice, "sign", new String[0]);
        assertEquals("You cannot edit that sign.", output.getLast());
        assertFalse(commands.signs.open(alice, target));
        assertEquals(1, dialogs.size());
    }

    @Test
    void signPrefillsCodesAndKeepsOtherLinesWhenEditingOrChangingTheColor() throws Exception {
        var commands = commands();
        var format = new SignFormatting(node -> true);
        var saved = new ArrayList<List<String>>();
        signTarget = new SignEditor.Target(List.of("Shop", "Town", "", ""),
                i -> format.spans(switch (i) {
                    case 0 -> "&a<b>Shop";
                    case 1 -> "<gradient:red:gold>Town";
                    default -> "";
                }), saved::add);
        for (var values : List.of(Map.of("line", "&a&lStore"), Map.of("line", "&a&lShop", "color", "red"),
                Map.of("line", "&a&lShop"), Map.of("line", "Shop"))) {
            commands.execute(alice, "sign", new String[0]);
            assertFalse(dialogs.getLast().contains("&a&lShop"));
            commands.dialogClick(alice, button(0), (k, t) -> null, null, ignored -> {});
            assertTrue(dialogs.getLast().contains("\"initial\":\"&a&lShop\""));
            commands.dialogClick(alice, button(0), (k, t) -> values.get(k), null, ignored -> {});
        }
        assertEquals(List.of("&a&lStore", "<red>&lShop", "Shop", "&rShop"),
                saved.stream().map(List::getFirst).toList());
        assertTrue(saved.stream().allMatch(lines -> lines.get(1).equals("Town")));
    }

    @Test
    void signPreviewRefreshesOnlyTheDraftAndSaveUsesTheLatestInputs() throws Exception {
        var commands = linkedCommands();
        var format = new SignFormatting(node -> true);
        var saved = new ArrayList<List<String>>();
        var relay = new ArrayList<String>();
        var target = new SignEditor.Target(List.of("Shop", "East", "", ""),
                i -> format.spans(i == 0 ? "&a<b>Shop" : i == 1 ? "East" : ""), saved::add);
        commands.execute(alice, "sign", new String[0]);
        assertTrue(commands.signs.open(alice, target));
        commands.dialogClick(alice, button(0), (k, t) -> null, null, relay::add);
        assertTrue(dialogs.getLast().contains("#55ff55"));
        var values = Map.of("line", "&lAB", "color", "red", "end", "gold", "style", "italic");
        String oldSave = button("Save");
        commands.dialogClick(alice, button("Preview"), (k, t) -> values.get(k), null, relay::add);
        var page = com.google.gson.JsonParser.parseString(dialogs.getLast()).getAsJsonObject();
        var parts = page.getAsJsonArray("body").get(0).getAsJsonObject()
                .getAsJsonObject("contents").getAsJsonArray("extra");
        assertEquals(2, parts.size());
        assertEquals("#ff5555", parts.get(0).getAsJsonObject().get("color").getAsString());
        assertEquals("#ffaa00", parts.get(1).getAsJsonObject().get("color").getAsString());
        assertEquals("B", parts.get(1).getAsJsonObject().get("text").getAsString());
        for (var part : parts) {
            assertTrue(part.getAsJsonObject().get("bold").getAsBoolean());
            assertTrue(part.getAsJsonObject().get("italic").getAsBoolean());
        }
        var inputs = page.getAsJsonArray("inputs");
        assertEquals(4, inputs.size());
        assertEquals("&lAB", inputs.get(0).getAsJsonObject().get("initial").getAsString());
        for (int i = 1; i < inputs.size(); i++) {
            var field = inputs.get(i).getAsJsonObject();
            var selected = field.getAsJsonArray("options").asList().stream()
                    .map(o -> o.getAsJsonObject()).filter(o -> o.get("initial").getAsBoolean())
                    .map(o -> o.get("id").getAsString()).toList();
            assertEquals(List.of(values.get(field.get("key").getAsString())), selected);
        }
        commands.dialogClick(alice, oldSave, (k, t) -> values.get(k), null, relay::add);
        commands.dialogClick(alice, button("Preview"), (k, t) -> k.equals("line") ? "" : null, null, relay::add);
        assertTrue(dialogs.getLast().contains("Empty line"));
        assertTrue(saved.isEmpty());
        commands.dialogClick(alice, button("Save"), (k, t) -> k.equals("line") ? "&bGate" : null, null, relay::add);
        assertEquals(List.of(List.of("&bGate", "East", "", "")), saved);
        assertTrue(relay.isEmpty());
    }

    @Test
    void signPreviewHonorsPermissionsAndKeepsUntrustedMarkupLiteral() throws Exception {
        var commands = commands();
        var saved = new ArrayList<List<String>>();
        signTarget = new SignEditor.Target(List.of("", "", "", ""), i -> List.of(), saved::add);
        denied.add("moonbase.sign.format.red");
        commands.execute(alice, "sign", new String[0]);
        click(commands, null, alice, "Line 1");
        String input = "&a&c<click:open_url:'https://example.org'>Shop</click>";
        commands.dialogClick(alice, button("Preview"), (k, t) -> k.equals("line") ? input : null, null, ignored -> {});
        var body = com.google.gson.JsonParser.parseString(dialogs.getLast()).getAsJsonObject().getAsJsonArray("body");
        assertTrue(body.toString().contains("#55ff55"));
        assertTrue(body.toString().contains("&c<click:open_url:"));
        assertFalse(body.toString().contains("click_event") || body.toString().contains("clickEvent"));
        click(commands, null, alice, "Back");
        assertTrue(dialogs.getLast().contains("Edit Sign"));
        assertTrue(saved.isEmpty());
    }

    @Test
    void signDialogBindsOneEditToItsPlayerAndRechecksPermissions() throws Exception {
        var commands = linkedCommands();
        var lines = List.of("Town", "East", "", "");
        var saved = new ArrayList<List<String>>();
        var relay = new ArrayList<String>();
        var target = new SignEditor.Target(lines, i -> commands.signs.formatting(alice).spans(lines.get(i)), saved::add);
        var values = Map.of("line", "&lShops", "color", "red", "end", "gold", "style", "italic");
        commands.execute(alice, "sign", new String[0]);
        assertFalse(commands.signs.open(bob, target));
        assertTrue(commands.signs.open(alice, target));
        commands.dialogClick(alice, button(1), (k, t) -> null, null, relay::add);
        assertTrue(dialogs.getLast().contains("\"initial\":\"East\""));
        String save = button(0);
        commands.dialogClick(bob, save, (k, t) -> values.get(k), null, relay::add);
        assertTrue(saved.isEmpty());
        commands.dialogClick(alice, save, (k, t) -> values.get(k), null, relay::add);
        commands.dialogClick(alice, save, (k, t) -> values.get(k), null, relay::add);
        assertEquals(List.of(List.of("Town", "<gradient:red:gold><italic>&lShops", "", "")), saved);
        for (String node : List.of("moonbase.command.sign", "moonbase.sign.format.red", "moonbase.sign.format.gradient")) {
            commands.execute(alice, "sign", new String[0]);
            assertTrue(commands.signs.open(alice, target));
            commands.dialogClick(alice, button(0), (k, t) -> null, null, relay::add);
            denied.add(node);
            commands.dialogClick(alice, button(0), (k, t) -> values.get(k), null, relay::add);
            denied.remove(node);
        }
        assertEquals(1, saved.size());
        assertTrue(relay.isEmpty());
        commands.execute(alice, "sign", new String[0]);
        advance(30_000);
        assertFalse(commands.signs.open(alice, target));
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
        position.set(new UtilityCommands.Position("world", 7, 65, 2, 0, 0));
        commands.samplePlayers(null);
        assertTrue(commands.away(alice.id()));
        commands.movementInput(alice, Movement.JUMP);
        commands.samplePlayers(null);
        assertFalse(commands.away(alice.id()));
        commands.execute(alice, "afk", new String[]{"on"});
        commands.disconnected(alice);
        assertTrue(!commands.away(alice.id()));
    }

    @Test
    void manualAndAutomaticAfkRefreshSleepOnlyOnTransitions() throws Exception {
        configure(utilities("afk-seconds", "30"));
        var commands = commands();
        idleMillis = 30_000;
        commands.samplePlayers(null);
        commands.samplePlayers(null);
        assertEquals(List.of("Alice:true"), sleepChanges);
        idleMillis = 0;
        commands.movementInput(bob, Movement.TRAVEL);
        commands.samplePlayers(null);
        assertTrue(commands.away(alice.id()));
        movement = Movement.TRAVEL;
        commands.samplePlayers(null);
        assertFalse(commands.away(alice.id()));
        movement = Movement.NONE;
        commands.execute(alice, "afk", new String[]{"on"});
        commands.execute(alice, "afk", new String[]{"on"});
        commands.execute(alice, "afk", new String[]{"off"});
        commands.execute(bob, "afk", new String[0]);
        configure(utilities("disabled-commands", "afk"));
        commands.samplePlayers(null);
        assertEquals(List.of("Alice:true", "Alice:false", "Alice:true", "Alice:false", "Bob:true", "Bob:false"), sleepChanges);
    }

    @Test
    void standaloneChatAndCommandsClearOnlyTheSendersAfkAndPreserveTheToggle() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            commands.execute(alice, "afk", new String[]{"on"});
            commands.commandInput(bob, "profile Alice");
            chat.intercept(bob, "Hello Alice");
            assertTrue(commands.away(alice.id()));
            chat.intercept(alice, "Hello Bob");
            assertFalse(commands.away(alice.id()));

            commands.execute(alice, "afk", new String[]{"on"});
            commands.commandInput(alice, "minecraft:list");
            assertFalse(commands.away(alice.id()));
            commands.commandInput(alice, "ping");

            commands.execute(alice, "afk", new String[]{"on"});
            commands.commandInput(alice, "afk on");
            commands.commandInput(alice, "moonbase:afk");
            assertTrue(commands.away(alice.id()));
            commands.execute(alice, "afk", new String[0]);
            assertFalse(commands.away(alice.id()));
            assertEquals(List.of("Alice:true", "Alice:false", "Alice:true", "Alice:false", "Alice:true", "Alice:false"), sleepChanges);
            chat.close();
            commands.close();
        }
    }

    @Test
    void linkedSleepUsesProxyAfkAndKeepsTextModeIndependent() throws Exception {
        var commands = linkedCommands();
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "1101001"));
        commands.commandInput(alice, "bed");
        assertTrue(commands.away(alice.id()));
        commands.execute(alice, "bed", new String[0]);
        assertFalse(dialogs.isEmpty());
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "1101011"));
        commands.execute(alice, "bed", new String[0]);
        assertTrue(clicks.contains("Alice: /moonbase:bed !confirm"));
        assertNull(commands.teleportAction(alice, Type.PREFERENCES, "1101010"));
        commands.samplePlayers((player, sample) -> {});
        assertTrue(commands.away(alice.id()));
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "11"));
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "1100001"));
        commands.disconnected(alice);
        assertFalse(commands.away(alice.id()));
        assertEquals(List.of("Alice:true", "Alice:false", "Alice:true", "Alice:false"), sleepChanges);
    }

    @Test
    void proxyChatAndCommandsClearAfkOnceAndRestartTheTimeout() {
        var tracker = new AfkTracker(clock);
        ActivityCommands.Messages messages = (key, fallback, values) -> output.add(key);
        UUID id = alice.id();
        assertFalse(tracker.input(id, messages));
        advance(299_999);
        tracker.sample(id, 700_000, false, 300, messages);
        assertFalse(tracker.away(id));
        advance(1);
        tracker.sample(id, 700_001, false, 300, messages);
        assertTrue(tracker.away(id));
        assertTrue(tracker.input(id, messages));
        assertFalse(tracker.input(id, messages));
        tracker.sample(id, 700_002, false, 300, messages);
        assertFalse(tracker.away(id));
        assertEquals(List.of("afk-on", "afk-off"), output);
    }

    @Test
    void linkedMovementMustComeFromThePlayerWhileAway() throws Exception {
        var commands = linkedCommands();
        var tracker = new AfkTracker(clock);
        ActivityCommands.Messages messages = (key, fallback, values) -> output.add(key);
        UUID id = alice.id();
        tracker.sample(id, 300_000, false, 300, messages);

        // Input before AFK, server-side displacement and a vanilla idle reset cannot wake Alice.
        commands.movementInput(alice, Movement.TRAVEL);
        commands.teleportAction(alice, Type.PREFERENCES, "1100001");
        position.set(new UtilityCommands.Position("world", 9, 64, 5, 0, 0));
        var sample = new AtomicReference<PlayerStats.Sample>();
        java.util.function.BiConsumer<Player, PlayerStats.Sample> relay = (player, report) -> {
            if (player == alice) sample.set(PlayerStats.Sample.decode(report.encode()));
        };
        commands.samplePlayers(relay);
        tracker.sample(id, sample.get().idleMillis(), sample.get().moved(), 300, messages);
        assertTrue(tracker.away(id));

        commands.movementInput(alice, Movement.TRAVEL);
        commands.movementInput(alice, Movement.NONE);
        commands.samplePlayers(relay);
        tracker.sample(id, sample.get().idleMillis(), sample.get().moved(), 300, messages);
        assertFalse(tracker.away(id));
        assertTrue(commands.away(id)); // The backend waits for Velocity's decision.
        commands.samplePlayers(relay);
        assertTrue(sample.get().moved());
        commands.teleportAction(alice, Type.PREFERENCES, "11");
        assertFalse(commands.away(id));
        commands.teleportAction(alice, Type.PREFERENCES, "1100001");
        commands.samplePlayers(relay);
        assertFalse(sample.get().moved());
        assertEquals(List.of("afk-on", "afk-off"), output);
    }

    @Test
    void extraArgumentsCannotDeleteLocationsOrChangeTheWarpTraveler() throws Exception {
        var commands = commands();
        for (String kind : List.of("home", "warp")) {
            commands.execute(alice, "set" + kind, new String[]{"base"});
            commands.execute(alice, "del" + kind, new String[]{"base", "extra"});
            assertEquals("Too many arguments for /del" + kind + ".", output.getLast());
            assertEquals(List.of("base"), commands.suggestions(alice, kind, List.of()));
        }
        commands.execute(alice, "warp", new String[]{"base", "Bob", "extra"});
        assertTrue(teleports.isEmpty());
    }

    @Test
    void qualifiedHomesRequireVisibilityAndPermissionIncludingBedWarmup() throws Exception {
        configure(utilities("teleport.delay-seconds", "2"));
        var commands = commands();
        var slot = CommandSyntax.slot("home", List.of());
        commands.execute(bob, "sethome", new String[]{"base"});
        assertEquals(List.of("Bob:base"), commands.suggestions(alice, "home", List.of(), "Bob:", slot));
        assertEquals(List.of("Bob:"), commands.suggestions(alice, "homes", List.of()));
        denied.add(UtilityCommands.VANISH_SEE);
        vanished.add(bob);
        assertTrue(commands.suggestions(alice, "home", List.of(), "Bob:", slot).isEmpty());
        vanished.remove(bob);
        bed.set(position.get());
        commands.execute(alice, "home", new String[]{"Bob:bed"});
        assertEquals("Teleporting in 2 second(s). Don't move.", output.getLast());
        denied.add("moonbase.command.home.others");
        assertTrue(commands.suggestions(alice, "home", List.of(), "Bob:", slot).isEmpty());
        advance(2_000);
        assertTrue(teleports.isEmpty());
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
    void homesOffersBedWithoutSavedHomesAndRechecksAccessOnClick() throws Exception {
        var commands = commands();
        denied.add("moonbase.command.bed");
        commands.homeMenu(alice, "");
        assertFalse(dialogs.getLast().contains("Teleport to Bed"));
        denied.remove("moonbase.command.bed");
        denied.add("moonbase.command.sethome");
        commands.homeMenu(alice, "");
        assertTrue(dialogs.getLast().contains("Teleport to Bed"));
        commands.dialogClick(alice, button(0), (k, type) -> null, null, ignored -> {});
        assertEquals("Your bed is either unset, missing or blocked.", output.getLast());

        bed.set(new UtilityCommands.Position("world", 35, 70, 20, 0, 0));
        for (String node : List.of("moonbase.command.bed", "moonbase.settings.homes")) {
            commands.homeMenu(alice, "");
            denied.add(node);
            commands.dialogClick(alice, button(0), (k, type) -> null, null, ignored -> {});
            assertEquals("You do not have permission to do that.", output.getLast());
            denied.remove(node);
        }
        assertTrue(teleports.isEmpty());
        commands.homeMenu(alice, "");
        commands.dialogClick(alice, button(0), (k, type) -> null, null, ignored -> {});
        assertEquals(List.of(bed.get()), teleports);
        configure(utilities("disabled-commands", "bed"));
        commands.homeMenu(alice, "");
        assertFalse(dialogs.getLast().contains("Teleport to Bed"));
        commands.close();
    }

    @Test
    void linkedBedUsesHomesApprovalAndConfirmationEvenWithASavedHomeNamedBed() throws Exception {
        var commands = linkedCommands();
        commands.execute(alice, "sethome", new String[]{"Bed"});
        bed.set(new UtilityCommands.Position("world", 35, 70, 20, 0, 0));
        var sent = new ArrayList<String>();
        commands.teleportAction(alice, Type.PREFERENCES, "1101");
        commands.teleportAction(alice, Type.HOME_MENU, "");
        commands.dialogClick(alice, button(2), (k, type) -> null, null, sent::add);
        assertEquals(List.of("bed"), sent);
        assertNull(commands.teleportAction(alice, Type.HOME_ACTION, "bed !confirm"));
        assertNull(commands.teleportAction(alice, Type.HOME_ACTION, "bed Bob"));
        assertEquals("", commands.teleportAction(alice, Type.HOME_ACTION, sent.getFirst()));
        assertTrue(dialogs.getLast().contains("Confirm Teleport"));
        assertTrue(teleports.isEmpty());
        commands.dialogClick(alice, button(0), (k, type) -> null, null, sent::add);
        assertEquals(List.of(bed.get()), teleports);
        assertEquals(List.of("bed"), sent);
        commands.close();
    }

    @Test
    void sharedHomesFollowRenamesButNeverSurviveDeletionOrRevocation() throws Exception {
        configure(utilities("teleport.delay-seconds", "1"));
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"base"});
        commands.execute(alice, "sharehome", new String[]{"base", "Bob"});
        commands.execute(alice, "renamehome", new String[]{"base", "mine"});
        commands = commands();
        assertEquals(List.of("Alice"), commands.suggestions(bob, "sharedhome", List.of()));
        assertEquals(List.of("mine"), commands.suggestions(bob, "sharedhome", List.of("alice")));
        assertEquals(List.of("Alice"), commands.suggestions(bob, "sharedhome", List.of("!confirm")));
        assertEquals(List.of("mine"), commands.suggestions(bob, "sharedhome", List.of("!confirm", "alice")));
        assertEquals(List.of("mine"), commands.suggestions(bob, "sharedhome", List.of(alice.id().toString())));
        assertTrue(commands.suggestions(alice, "sharedhome", List.of()).isEmpty());
        assertEquals(List.of("mine"), commands.suggestions(alice, "unsharehome", List.of()));
        assertEquals(List.of("Bob"), commands.suggestions(alice, "unsharehome", List.of("Mine")));
        assertTrue(commands.suggestions(alice, "unsharehome", List.of("base")).isEmpty());
        commands.execute(bob, "sharedhome", new String[]{"Alice", "mine"});
        advance(1100);
        assertEquals(1, teleports.size());
        commands.execute(bob, "sharedhome", new String[]{"Alice", "mine"});
        commands.execute(alice, "unsharehome", new String[]{"mine", "Bob"});
        assertTrue(commands.suggestions(bob, "sharedhome", List.of()).isEmpty());
        assertTrue(commands.suggestions(alice, "unsharehome", List.of()).isEmpty());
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
    void directionalTapCancelsWarmupEvenBetweenSamplesButJumpingAndDriftingDoNot() throws Exception {
        configure(utilities("teleport.delay-seconds", "3"));
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"base"});
        output.clear();

        commands.execute(alice, "home", new String[]{"base"});
        commands.movementInput(alice, Movement.JUMP);
        position.set(new UtilityCommands.Position("world", 5, 67, 2, 90, 10));
        commands.movementInput(bob, Movement.TRAVEL);
        advance(250);
        assertEquals(1, output.size());
        commands.movementInput(alice, Movement.TRAVEL);
        commands.movementInput(alice, Movement.NONE);
        advance(250);
        assertEquals("Teleport cancelled because you moved.", output.getLast());
        for (int tick = 0; tick < 20; tick++) {
            advance(250);
        }
        assertEquals(2, output.size());
    }

    @Test
    void passiveDisplacementAndDisabledCancellationAllowTravel() throws Exception {
        configure(utilities("teleport.delay-seconds", "1"));
        var commands = commands();
        var destination = position.get();
        commands.execute(alice, "sethome", new String[]{"base"});
        commands.execute(alice, "home", new String[]{"base"});
        position.set(new UtilityCommands.Position("world", 8, 61, -4, 0, 0));
        advance(1000);
        assertEquals(List.of(destination), teleports);

        configure(utilities("teleport.delay-seconds", "1", "teleport.cancel-on-move", "false"));
        commands.execute(alice, "home", new String[]{"base"});
        movement = Movement.TRAVEL;
        commands.movementInput(alice, movement);
        advance(1000);
        assertEquals(List.of(destination, destination), teleports);
    }

    @Test
    void movementTracksDirectionAndVerticalControlsButAllowsAnOrdinaryJump() {
        assertEquals(Movement.NONE, Movement.of(false, false, false, false, false, false, true));
        assertEquals(Movement.JUMP, Movement.of(false, false, false, false, true, false, false));
        assertEquals(Movement.TRAVEL, Movement.of(false, false, false, false, true, false, true));
        assertEquals(Movement.TRAVEL, Movement.of(false, false, false, false, false, true, true));
        assertEquals(Movement.TRAVEL, Movement.of(false, false, true, false, false, false, false));
    }

    @Test
    void velocityConfirmsItsOwnWarmup() throws Exception {
        configure(utilities("teleport.delay-seconds", "1"));
        var commands = commands();

        String reply = commands.teleportAction(alice, dev.tkkr.moonbase.link.BackendActions.Type.TRAVEL_START, "");
        String token = reply.split(" ")[0];
        assertEquals("1000", reply.split(" ")[1]);
        position.set(new UtilityCommands.Position("world", 8, 61, -4, 0, 0));
        advance(1_000);
        assertEquals(null, commands.teleportAction(alice, dev.tkkr.moonbase.link.BackendActions.Type.TRAVEL_CHECK, "other"));
        assertEquals("", commands.teleportAction(alice, dev.tkkr.moonbase.link.BackendActions.Type.TRAVEL_CHECK, token));
        assertEquals(null, commands.teleportAction(alice, dev.tkkr.moonbase.link.BackendActions.Type.TRAVEL_CHECK, token));
    }

    @Test
    void linkedWarmupsRejectTappedAndHeldInputIncludingAtFinalCheck() throws Exception {
        configure(utilities("teleport.delay-seconds", "1"));
        var commands = linkedCommands();
        String token = commands.teleportAction(alice, Type.TRAVEL_START, "").split(" ")[0];
        commands.movementInput(alice, Movement.TRAVEL);
        assertNull(commands.teleportAction(alice, Type.TRAVEL_CHECK, token));
        token = commands.teleportAction(alice, Type.TRAVEL_START, "").split(" ")[0];
        movement = Movement.TRAVEL;
        assertNull(commands.teleportAction(alice, Type.TRAVEL_CHECK, token));
        movement = Movement.NONE;
        assertNull(commands.teleportAction(alice, Type.TRAVEL_CHECK, token));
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

    private String button(String label) {
        var actions = com.google.gson.JsonParser.parseString(dialogs.getLast()).getAsJsonObject().getAsJsonArray("actions");
        for (int i = 0; i < actions.size(); i++) {
            if (actions.get(i).getAsJsonObject().get("label").toString().contains(label)) return button(i);
        }
        throw new AssertionError("Missing button " + label + " on " + dialogs.getLast());
    }

    private void click(UtilityCommands<Player> commands, StandaloneChat<Player> chat, Player player, String label) {
        commands.dialogClick(player, button(label), (key, type) -> null, chat, ignored -> {});
    }

    private String button(int index) {
        String page = dialogs.getLast();
        assertFalse(page.contains("run_command") || page.contains("route") || page.contains("/moonbase"));
        var action = com.google.gson.JsonParser.parseString(page).getAsJsonObject().getAsJsonArray("actions")
                .get(index).getAsJsonObject().getAsJsonObject("action");
        assertEquals("minecraft:dynamic/custom", action.get("type").getAsString());
        return action.get("id").getAsString();
    }

    @Test
    void settingsArePublicButEachSectionAndItsNestedPagesCanBeDenied() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            assertEquals(9, DialogSettings.PERMISSIONS.size());
            assertTrue(DialogSettings.PERMISSIONS.stream().allMatch(StandaloneChat::publiclyAvailable));
            for (String key : DialogSettings.SECTIONS.keySet()) {
                String node = "moonbase.settings." + (key.equals("leaders") ? "leaderboards" : key);
                assertTrue(DialogSettings.PERMISSIONS.contains(node));
                denied.add(node);
                chat.execute(alice, "moonbase", new String[]{"settings"}, UtilityCommands.COMMANDS);
                assertFalse(dialogs.getLast().contains(DialogActions.OPEN + key), key);
                chat.execute(alice, "moonbase", new String[]{"settings", "ui", key}, UtilityCommands.COMMANDS);
                assertTrue(dialogs.getLast().contains("permission"), key);
                denied.remove(node);
            }
            denied.add("moonbase.settings.chat");
            commands.dialogClick(alice, DialogActions.OPEN + "chat", (k, type) -> null, chat, ignored -> {});
            assertTrue(dialogs.getLast().contains("permission"));
            chat.execute(alice, "moonbase", new String[]{"settings", "ui", "channels"}, UtilityCommands.COMMANDS);
            assertTrue(dialogs.getLast().contains("permission"));
            chat.execute(alice, "moonbase", new String[]{"settings", "text"}, UtilityCommands.COMMANDS);
            assertFalse(clicks.contains("Alice: /moonbase settings notifications"));
            assertTrue(clicks.contains("Alice: /moonbase settings fullbright on"));
            chat.execute(alice, "moonbase", new String[]{"settings", "deaths", "off"}, UtilityCommands.COMMANDS);
            assertEquals("You do not have permission to do that.", output.getLast());
            denied.add("moonbase.settings");
            assertFalse(chat.childAvailable(alice, "settings"));
            commands.dialogClick(alice, DialogActions.OPEN + "friends", (k, type) -> null, chat, ignored -> {});
            assertTrue(dialogs.getLast().contains("permission"));
            clicks.clear();
            chat.execute(alice, "moonbase", new String[]{"settings", "text"}, UtilityCommands.COMMANDS);
            assertTrue(clicks.isEmpty());
            assertEquals("You do not have permission to do that.", output.getLast());
            commands.execute(alice, "fullbright", new String[]{"on"});
            assertEquals("Fullbright enabled.", output.getLast());
            chat.close();
            commands.close();
        }
    }

    @Test
    void revokingAMenuRejectsOpenActionsWithoutDisablingCommandsOrTravelConfirmation() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            commands.dialogClick(alice, DialogActions.OPEN + "gameplay", (k, type) -> null, chat, ignored -> {});
            denied.add("moonbase.settings.gameplay");
            commands.dialogClick(alice, button(0), (k, type) -> null, chat, ignored -> {});
            assertTrue(dialogs.getLast().contains("permission"));
            assertTrue(brightness.isEmpty());
            commands.teleportAction(alice, Type.DIALOG, TravelDialogs.homes("Homes", List.of(), k -> true, "save cabin").json());
            denied.add("moonbase.settings.homes");
            commands.dialogClick(alice, button(0), (k, type) -> null, chat, ignored -> {});
            assertEquals("You do not have permission to do that.", output.getLast());
            commands.execute(alice, "sethome", new String[]{"cabin"});
            assertTrue(output.getLast().contains("Home cabin set"));
            denied.add("moonbase.settings");
            commands.teleportAction(alice, Type.DIALOG, TravelDialogs.confirmation("home", "cabin").page());
            commands.dialogClick(alice, button(0), (k, type) -> null, chat, ignored -> {});
            assertTrue(output.getLast().contains("Teleported you to home cabin"), output.toString());
            chat.close();
            commands.close();
        }
    }

    @Test
    void linkedHomeButtonsNeedProxyApprovalAndStillCheckTheLocalCommand() throws Exception {
        var linked = linkedCommands();
        var sent = new ArrayList<String>();
        linked.teleportAction(alice, Type.DIALOG, TravelDialogs.homes("Homes", List.of(), k -> true, "save cabin").json());
        linked.dialogClick(alice, button(0), (k, type) -> null, null, sent::add);
        assertEquals(List.of("sethome cabin"), sent);
        assertTrue(output.isEmpty());
        assertNull(linked.teleportAction(alice, Type.HOME_ACTION, "tpa Bob"));
        assertNull(linked.teleportAction(alice, Type.HOME_ACTION, "home !confirm cabin"));
        denied.add("moonbase.command.sethome");
        linked.teleportAction(alice, Type.HOME_ACTION, sent.getFirst());
        assertEquals("You do not have permission to do that.", output.getLast());
        denied.remove("moonbase.command.sethome");
        linked.teleportAction(alice, Type.HOME_ACTION, sent.getFirst());
        assertTrue(output.getLast().contains("Home cabin set"));
        linked.close();
    }

    @Test
    void nativeClicksArePersonalSingleUseAndBoundToTheCurrentPage() throws Exception {
        var commands = linkedCommands();
        var sent = new ArrayList<String>();
        var page = new DialogPage("Lookup", 1, "settings").text("Name", 32)
                .action("Stats", "Look up a player.", "settings ui stats $(name)").json();
        commands.teleportAction(alice, Type.DIALOG, page);
        String lookup = button(0);
        commands.dialogClick(bob, lookup, (key, kind) -> "Alice", null, sent::add);
        commands.dialogClick(alice, lookup, (key, kind) -> "Bob", null, sent::add);
        commands.dialogClick(alice, lookup, (key, kind) -> "Alice", null, sent::add);
        assertEquals(List.of("settings ui stats Bob"), sent);
        commands.teleportAction(alice, Type.DIALOG, page);
        commands.dialogClick(alice, button(0), (key, kind) -> "Bob /op Bob", null, sent::add);
        assertTrue(dialogs.getLast().contains("Check the input"));
        commands.teleportAction(alice, Type.DIALOG, page);
        String stale = button(0);
        commands.teleportAction(alice, Type.DIALOG, page);
        commands.dialogClick(alice, stale, (key, kind) -> "Alice", null, sent::add);
        advance(301_000);
        commands.dialogClick(alice, button(0), (key, kind) -> "Alice", null, sent::add);
        assertTrue(dialogs.getLast().contains("expired"));
        commands.teleportAction(alice, Type.DIALOG, page);
        commands.disconnected(alice);
        commands.dialogClick(alice, button(0), (key, kind) -> "Alice", null, sent::add);
        commands.dialogClick(alice, "moonbase:menu/open/reload", (key, kind) -> null, null, sent::add);
        assertEquals(List.of("settings ui stats Bob"), sent);
        commands.close();
    }

    @Test
    void openingPagesAndGoingBackNeverClearTheDialogUntilDone() throws Exception {
        var commands = linkedCommands();
        var sent = new ArrayList<String>();
        commands.dialogClick(alice, "moonbase:menu/open/chat", (k, type) -> null, null, sent::add);
        commands.teleportAction(alice, Type.DIALOG, new DialogPage("Chat", 1, "settings")
                .toggle("Sounds", "ON", "Play a sound when mentioned.", "settings ui chat sounds off").json());
        assertFalse(dialogs.getLast().contains("exit_action"));
        var buttons = com.google.gson.JsonParser.parseString(dialogs.getLast()).getAsJsonObject().getAsJsonArray("actions");
        assertEquals("Play a sound when mentioned.", buttons.get(0).getAsJsonObject().get("tooltip").getAsString());
        assertEquals("Return to the previous menu.", buttons.get(1).getAsJsonObject().get("tooltip").getAsString());
        commands.dialogClick(alice, button(1), (k, type) -> null, null, sent::add);
        assertEquals(List.of("settings ui chat", "settings"), sent);
        assertEquals(0, closedDialogs);
        commands.dialogClick(alice, DialogActions.CLOSE, (k, type) -> null, null, sent::add);
        assertEquals(1, closedDialogs);
        assertEquals(2, sent.size());
        commands.close();
    }

    @Test
    void gameplayUsesSavedPowerToolPauseAndPrivateOptInDeathCoordinates() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            commands.died(alice);
            assertTrue(addressed.isEmpty());
            commands.dialogClick(alice, "moonbase:menu/open/gameplay", (k, t) -> null, chat, ignored -> {});
            assertTrue(dialogs.getLast().contains("Private Death Coordinates"));
            commands.dialogClick(alice, button("Private Death Coordinates"), (k, t) -> null, chat, ignored -> {});
            commands.died(alice);
            assertEquals(List.of("Alice: You died at 1.00, 64.00, 2.00 in world."), addressed);
            commands.dialogClick(alice, button("Power Tools"), (k, t) -> null, chat, ignored -> {});
            assertFalse(new PowerTools(directory).enabled(alice.id()));
            commands.execute(alice, "ptt", new String[0]);
            assertTrue(commands.powerToolsEnabled(alice.id()));
            denied.add("moonbase.command.getpos");
            addressed.clear();
            commands.died(alice);
            assertTrue(addressed.isEmpty());
            chat.close();
            commands.close();
        }
    }

    @Test
    void calculatorUsesFloorAndTheExplicitSourceWithoutMoving() throws Exception {
        var commands = commands();
        position.set(new UtilityCommands.Position("world", -0.5, 70, -8.1, 0, 0));
        commands.execute(alice, "nethercoords", new String[0]);
        assertTrue(output.getLast().contains("Nether X/Z: <aqua>-1, -2"));
        commands.execute(alice, "nethercoords", new String[]{"-3", "17", "nether"});
        assertTrue(output.getLast().contains("Overworld X/Z: <aqua>-24, 136"));
        for (String invalid : List.of("NaN", "Infinity", "0x1p4", "1d", "30000001")) {
            commands.execute(alice, "nethercoords", new String[]{invalid, "0"});
            assertTrue(output.getLast().contains("Usage"), invalid);
        }
        assertTrue(teleports.isEmpty());
        commands.close();
    }

    @Test
    void linkedGameplayCombinesFieldsAndBlocksTravelEvenWithHiddenTimer() throws Exception {
        var commands = linkedCommands();
        var prefs = Map.of("combattimer", false, "refill", true, "sitting", true,
                "direction", true, "clock", true, "biome", true, "coordinates", true);
        var options = Gameplay.read(prefs, key -> !key.equals("sitting"), false);
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "11" + options.suffix()));
        assertTrue(commands.gameplayEnabled(alice, "refill"));
        assertFalse(commands.gameplayEnabled(alice, "sitting"));
        assertEquals("1/64/2 · S · Dark forest · 00:00", actionBars.getLast());
        assertEquals("06:00", GameplayEffects.clock(24000));
        assertEquals("NE", GameplayEffects.heading(-135));
        commands.combatHit(alice, bob);
        advance(14001);
        assertEquals("blocked", commands.teleportAction(alice, Type.COMBAT_CHECK, ""));
        assertNull(commands.teleportAction(alice, Type.TRAVEL_START, ""));
        assertNull(commands.teleport(alice, position.get()));
        assertTrue(output.getLast().contains("1s while in combat"));
        assertTrue(teleports.isEmpty());
        advance(999);
        assertEquals("clear", commands.teleportAction(alice, Type.COMBAT_CHECK, ""));
        assertNotNull(commands.teleport(alice, position.get()));
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "11"));
        assertFalse(commands.gameplayEnabled(alice, "refill"));
        commands.close();
    }

    @Test
    void standaloneAlertsMenuOnlyOffersLocalOptionsToAuthorisedStaff() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var chat = chat(link, commands());
            chat.execute(alice, "moonbase", new String[]{"staff"}, UtilityCommands.COMMANDS);
            assertTrue(output.stream().anyMatch(line -> line.contains("[Alerts]")));
            chat.execute(alice, "alert", new String[0], UtilityCommands.COMMANDS);
            assertTrue(output.stream().anyMatch(line -> line.contains("[New notice]")));
            output.clear();
            chat.execute(alice, "moonbase", "alert menu show".split(" "), UtilityCommands.COMMANDS);
            assertTrue(output.stream().anyMatch(line -> line.contains("[Always]")));
            assertTrue(output.stream().anyMatch(line -> line.contains("[Write message]")));
            assertFalse(output.stream().anyMatch(line -> line.contains("discord") || line.contains("[All servers]")));
            assertTrue(bars.isEmpty());

            output.clear();
            denied.add("moonbase.command.alert");
            chat.execute(alice, "moonbase", new String[]{"staff"}, UtilityCommands.COMMANDS);
            chat.execute(alice, "alert", "menu show".split(" "), UtilityCommands.COMMANDS);
            assertFalse(output.stream().anyMatch(line -> line.contains("[Alerts]") || line.contains("[Write message]")));
            chat.close();
        }
    }

    @Test
    void standaloneAlertsStackListAndStopIndependently() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var chat = chat(link, commands());
            chat.execute(alice, "alert", "show 0 red bar Welcome".split(" "), UtilityCommands.COMMANDS);
            String id = bars.keySet().iterator().next();
            assertTrue(output.getLast().contains(id));
            chat.execute(alice, "moonbase", "alert countdown 1m10s green all Start".split(" "), UtilityCommands.COMMANDS);
            assertEquals(2, bars.size());
            assertTrue(addressed.stream().anyMatch(line -> line.startsWith("Bob: ") && line.contains("Start · 1:10")));
            chat.execute(alice, "alert", "show 1s red chat Hi".split(" "), UtilityCommands.COMMANDS);
            var slot = CommandSyntax.slot("alert", List.of("stop"));
            assertEquals(List.copyOf(bars.keySet()), chat.suggestions(alice, "alert", List.of("stop"), slot));
            denied.add("moonbase.command.alert");
            assertTrue(chat.suggestions(bob, "alert", List.of("stop"), slot).isEmpty());
            denied.remove("moonbase.command.alert");
            advance(1000);
            chat.tickAlert();
            chat.execute(alice, "alert", new String[]{"list"}, UtilityCommands.COMMANDS);
            assertTrue(output.getLast().contains("Start · 1:09"));
            assertEquals(1, addressed.stream().filter(line -> line.startsWith("Bob: ") && line.contains("Start ·")).count());
            chat.execute(alice, "alert", new String[]{"stop", id}, UtilityCommands.COMMANDS);
            assertEquals(1, bars.size());
            assertFalse(bars.containsKey(id));
            chat.execute(alice, "alert", new String[]{"stop", id}, UtilityCommands.COMMANDS);
            assertTrue(output.getLast().contains("No active alert"));
            advance(69000);
            chat.tickAlert();
            assertTrue(bars.isEmpty());
            chat.execute(alice, "alert", "show 0 red bar Bye".split(" "), UtilityCommands.COMMANDS);
            chat.close();
            assertTrue(bars.isEmpty());
        }
    }

    @Test
    void alertFramesExpireAndChatTokensStayLiteral() {
        var alert = Alert.parse("countdown 90 blue all Treasure hunt".split(" "), true);
        assertNotNull(alert);
        assertEquals("Treasure hunt · 1:30", alert.frame(0).title());
        assertEquals(0.5f, alert.frame(45000).progress());
        assertEquals("Treasure hunt · 0:01", alert.frame(89999).title());
        assertNull(alert.frame(90000));
        assertEquals(alert, Alert.parse(alert.encode().split(" ", 5), true));
        assertNull(Alert.parse("show 60 red discord Hi".split(" "), false));
        assertNull(Alert.parse("countdown 0 green all Hi".split(" "), true));
        assertNull(Alert.STOP.frame(0));
        assertEquals("🤣😭💀 42 ms :missing: 👍", ChatTokens.expand(":rofl::sob::skull: [ping] :missing: :+1:", 42));
        assertEquals(":missing💀", ChatTokens.expand(":missing:skull:", 10));
    }

    @Test
    void combatTagsBothPlayersAndRefreshesUntilTheExactDeadline() throws Exception {
        configure(utilities("combat-log-seconds", "3"));
        var commands = commands();
        commands.combatHit(alice, alice);
        assertTrue(actionBars.isEmpty());
        commands.combatHit(alice, bob);
        assertEquals(List.of("Combat: 3s", "Combat: 3s"), actionBars);
        advance(2999);
        commands.gameplayTick();
        assertEquals("Combat: 1s", actionBars.getLast());
        commands.combatHit(bob, alice);
        advance(2999);
        commands.combatLogout(alice);
        commands.combatLogout(alice);
        assertEquals(List.of("suicide"), gameplay);
        commands.disconnected(alice);
        advance(1);
        commands.combatLogout(bob);
        assertEquals(1, gameplay.size());
        commands.combatHit(alice, bob);
        advance(3000);
        commands.gameplayTick();
        assertEquals("", actionBars.getLast());
        commands.combatLogout(alice);
        commands.combatLogout(bob);
        assertEquals(1, gameplay.size());
        commands.close();
    }

    @Test
    void deathBypassAndDisablePreventLogoutDeaths() throws Exception {
        var commands = commands();
        commands.combatHit(alice, bob);
        commands.died(bob);
        commands.combatLogout(bob);
        denied.remove(Gameplay.COMBAT_BYPASS);
        commands.combatLogout(alice);
        actionBars.clear();
        commands.combatHit(alice, bob);
        assertTrue(actionBars.isEmpty());
        denied.add(Gameplay.COMBAT_BYPASS);
        commands.combatHit(alice, bob);
        configure(utilities("combat-log-seconds", "0"));
        commands.combatLogout(alice);
        commands.gameplayTick();
        commands.combatHit(alice, bob);
        configure(UtilitySettings.DEFAULTS);
        commands.combatLogout(bob);
        assertTrue(gameplay.isEmpty());
        commands.close();
    }

    @Test
    void combatTimerToggleOnlyChangesTheHudAndKeepsCoordinates() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            commands.dialogClick(alice, DialogActions.OPEN + "gameplay", (k, t) -> null, chat, ignored -> {});
            assertTrue(dialogs.getLast().contains("Combat Timer"));
            commands.dialogClick(alice, button("Coordinates HUD"), (k, t) -> null, chat, ignored -> {});
            commands.combatHit(bob, alice);
            assertEquals("X/Y/Z   1  /  64  /  2   ·   Combat: 15s", actionBars.getLast());
            commands.dialogClick(alice, button("Combat Timer"), (k, t) -> null, chat, ignored -> {});
            assertFalse(chat.receives(alice.id(), "combattimer"));
            assertEquals("X/Y/Z   1  /  64  /  2", actionBars.getLast());
            commands.combatLogout(alice);
            assertEquals(List.of("suicide"), gameplay);
            denied.remove(Gameplay.COMBAT_BYPASS);
            commands.dialogClick(alice, DialogActions.OPEN + "gameplay", (k, t) -> null, chat, ignored -> {});
            assertFalse(dialogs.getLast().contains("Combat Timer"));
            chat.close();
            commands.close();
        }
    }

    @Test
    void linkedCombatUsesOnlyTheProxyGrantAndSeparatesItFromHidingTheTimer() throws Exception {
        var commands = linkedCommands();
        var hidden = Gameplay.read(Map.of("combattimer", false), key -> true, false);
        var exempt = Gameplay.read(Map.of(), key -> true, true);
        denied.remove(Gameplay.COMBAT_BYPASS);
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "11" + exempt.suffix()));
        assertEquals("", commands.teleportAction(bob, Type.PREFERENCES, "11" + hidden.suffix()));
        assertNull(commands.teleportAction(bob, Type.PREFERENCES, "11:0:0:SERVER:SERVER:INVALID"));
        commands.combatHit(alice, bob);
        assertTrue(actionBars.isEmpty());
        commands.combatLogout(alice);
        assertTrue(gameplay.isEmpty());
        commands.combatLogout(bob);
        assertEquals(List.of("suicide"), gameplay);
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "11"));
        commands.combatHit(alice, bob);
        assertEquals(List.of("Combat: 15s"), actionBars);
        commands.combatLogout(alice);
        assertEquals(2, gameplay.size());
        commands.close();
    }

    @Test
    void gameplaySlidersValidateValuesAndRespectDisabledAfk() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            commands.dialogClick(alice, "moonbase:menu/open/gameplay", (k, t) -> null, chat, ignored -> {});
            commands.dialogClick(alice, button("AFK Timeout"), (k, t) -> null, chat, ignored -> {});
            assertTrue(dialogs.getLast().contains("minecraft:number_range"));
            assertTrue(dialogs.getLast().contains("gray"));
            commands.dialogClick(alice, button(0), (key, kind) -> {
                assertEquals("timeout", key);
                assertEquals("number", kind);
                return "2.0";
            }, chat, ignored -> {});
            assertTrue(dialogs.getLast().contains("2 min"));
            var prefs = commands.social.preferences(alice.id()).toCompletableFuture().join();
            assertEquals(120, Gameplay.afkSeconds(prefs, 300));
            assertEquals(0, Gameplay.afkSeconds(prefs, 0));
            idleMillis = 119999;
            commands.samplePlayers(null);
            assertFalse(commands.away(alice.id()));
            idleMillis++;
            commands.samplePlayers(null);
            assertTrue(commands.away(alice.id()));
            commands.dialogClick(alice, button("AFK Timeout"), (k, t) -> null, chat, ignored -> {});
            commands.dialogClick(alice, button(1), (k, t) -> null, chat, ignored -> {});
            assertEquals(300, Gameplay.afkSeconds(commands.social.preferences(alice.id()).toCompletableFuture().join(), 300));
            commands.dialogClick(alice, button("Durability Threshold"), (k, t) -> null, chat, ignored -> {});
            commands.dialogClick(alice, button(0), (k, t) -> "50.5", chat, ignored -> {});
            assertEquals(10, Gameplay.warning(commands.social.preferences(alice.id()).toCompletableFuture().join()));
            denied.add(Gameplay.permission("personaltime"));
            commands.dialogClick(alice, "moonbase:menu/open/gameplay", (k, t) -> null, chat, ignored -> {});
            assertFalse(dialogs.getLast().contains("Personal Time"));
            chat.close();
            commands.close();
        }
    }

    @Test
    void linkedGameplayKeepsAlertsPrivateAndResetsCleanly() throws Exception {
        var commands = linkedCommands();
        var options = new Gameplay(true, 20, Gameplay.Time.NOON, Gameplay.Weather.RAIN, Gameplay.Combat.SHOW);
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "11011" + options.suffix()));
        assertTrue(commands.confirmTravel(alice));
        assertEquals(List.of(options), environments);
        for (String invalid : List.of("11:0:51:NOON:CLEAR", "11:0:1:INVALID:RAIN", "11:0:2", "11:", "11:2:1:SERVER:RAIN")) {
            assertNull(commands.teleportAction(alice, Type.PREFERENCES, invalid));
        }
        position.set(new UtilityCommands.Position("world", -0.5, 70, -42.1, 0, 0));
        gear.add(new Gameplay.Gear("offhand", "pickaxe", "Pickaxe", 21, 100));
        commands.gameplayTick();
        assertEquals("X/Y/Z   -1  /  70  /  -43", actionBars.getLast());
        assertTrue(addressed.isEmpty());
        gear.set(0, new Gameplay.Gear("offhand", "pickaxe", "Pickaxe", 20, 100));
        commands.gameplayTick();
        commands.gameplayTick();
        assertEquals(List.of("Alice: Pickaxe has 20% durability left (20/100)."), addressed);
        gear.set(0, new Gameplay.Gear("offhand", "pickaxe", "Pickaxe", 95, 100));
        commands.gameplayTick();
        gear.set(0, new Gameplay.Gear("offhand", "pickaxe", "Pickaxe", 12, 100));
        commands.gameplayTick();
        assertEquals(2, addressed.size());
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "11"));
        commands.gameplayTick();
        assertEquals(Gameplay.DEFAULT, environments.getLast());
        assertEquals("", actionBars.getLast());
        assertEquals(2, addressed.size());
        commands.close();
    }

    @Test
    void linkedDeathCoordinatesKeepConfirmationAndFullbrightIndependent() throws Exception {
        var commands = linkedCommands();
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "11001"));
        assertFalse(commands.confirmTravel(alice));
        assertFalse(commands.fullbrightSelected(alice.id()));
        commands.died(alice);
        assertEquals(1, addressed.size());
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "11011"));
        assertTrue(commands.confirmTravel(alice));
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "1101"));
        commands.died(alice);
        assertEquals(1, addressed.size());
        assertNull(commands.teleportAction(alice, Type.PREFERENCES, "11010"));
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "110101"));
        commands.died(alice);
        assertEquals(1, addressed.size());
        commands.execute(alice, "bed", new String[0]);
        assertTrue(clicks.contains("Alice: /moonbase:bed !confirm"));
        assertTrue(dialogs.isEmpty());
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "110111"));
        commands.died(alice);
        assertEquals(3, addressed.size());
        commands.close();
    }

    @Test
    void settingsCommandAndBackShowTheSameMenuAndRecheckFriendsAccess() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            settings(chat, alice, "");
            String menu = dialogs.getLast();
            assertEquals(DialogActions.OPEN + "friends", button("Friends"));
            click(commands, chat, alice, "Settings");
            click(commands, chat, alice, "Chat Settings");
            click(commands, chat, alice, "Back");
            click(commands, chat, alice, "Back");
            assertEquals(menu, dialogs.getLast());
            click(commands, chat, alice, "Friends");
            assertTrue(dialogs.getLast().contains("Send Friend Request"));
            click(commands, chat, alice, "Back");
            assertEquals(DialogActions.OPEN + "friends", button("Friends"));
            click(commands, chat, alice, "Groups");
            denied.add("moonbase.settings.friends");
            click(commands, chat, alice, "Back");
            assertEquals(DialogActions.OPEN + "groups", button("Groups"));
            assertFalse(dialogs.getLast().contains(DialogActions.OPEN + "friends"));
            settings(chat, alice, "");
            assertFalse(dialogs.getLast().contains(DialogActions.OPEN + "friends"));
            chat.close();
            commands.close();
        }
    }

    @Test
    void customFriendsButtonMatchesPauseAndQuickActionsEvenWhenChatUsesTextMode() throws Exception {
        configure(utilities("settings-menu.buttons", "friends=Contacts,homes=Bases", "settings-menu.quick-actions", "true"));
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            var pack = DialogPack.write(directory.resolve("menu"), settings.get().utilities().menu());
            String hub = java.nio.file.Files.readString(pack.resolve("data/moonbase/dialog/settings.json"));
            for (String tag : List.of("pause_screen_additions", "quick_actions")) {
                assertTrue(java.nio.file.Files.readString(pack.resolve("data/minecraft/tags/dialog/" + tag + ".json"))
                        .contains("moonbase:settings"));
            }
            settings(chat, alice, "");
            assertEquals(hub, dialogs.getLast());
            assertEquals(DialogActions.OPEN + "friends", button("Contacts"));
            settings(chat, alice, "textmode on");
            click(commands, chat, alice, "Contacts");
            assertTrue(dialogs.getLast().contains("Send Friend Request"));
            click(commands, chat, alice, "Back");
            assertEquals(hub, dialogs.getLast());
            chat.close();
            commands.close();
        }
    }

    @Test
    void changeChannelShortcutReturnsToItsOriginAndRespectsChatAccess() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            settings(chat, alice, "");
            assertEquals(DialogActions.OPEN + "settings", button("Settings"));
            assertEquals(DialogActions.OPEN + "sending", button("Change Channel"));
            settings(chat, alice, "textmode on");
            click(commands, chat, alice, "Change Channel");
            assertTrue(dialogs.getLast().contains("Send Messages to"));
            click(commands, chat, alice, "Back");
            assertEquals(DialogActions.OPEN + "sending", button("Change Channel"));
            settings(chat, alice, "textmode off");
            click(commands, chat, alice, "Settings");
            click(commands, chat, alice, "Chat Settings");
            assertFalse(dialogs.getLast().contains("Auto-Join Group Voice"));
            click(commands, chat, alice, "Change Channel");
            click(commands, chat, alice, "Back");
            assertTrue(dialogs.getLast().contains("Private Messages"));
            for (String node : List.of("moonbase.settings.chat", "moonbase.command.channel")) {
                denied.add(node);
                settings(chat, alice, "");
                assertFalse(dialogs.getLast().contains("Change Channel"));
                commands.dialogClick(alice, DialogActions.OPEN + "sending", (k, type) -> null, chat, ignored -> {});
                assertFalse(dialogs.getLast().contains("Send Messages to"));
                denied.remove(node);
            }
            chat.close();
            commands.close();
        }
    }

    @Test
    void nativeTogglesSaveOneRowPerClickAndCheckPermissionsAgain() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.execute(alice, "moonbase", new String[]{"settings"}, UtilityCommands.COMMANDS);
            assertTrue(dialogs.getLast().contains("moonbase:menu/open/settings"));
            assertFalse(dialogs.getLast().contains("moonbase:menu/open/gameplay"));
            click(commands, chat, alice, "Settings");
            assertTrue(dialogs.getLast().contains("Chat Settings"));
            assertTrue(dialogs.getLast().contains("Friends Settings"));
            assertTrue(dialogs.getLast().contains("Teleport Settings"));
            click(commands, chat, alice, "Gameplay Settings");
            assertEquals(button(1), button("Automatic AFK Detection"));
            assertEquals(button(2), button("AFK Timeout"));
            assertFalse(dialogs.getLast().contains("Save changes"));
            denied.add("moonbase.command.fullbright");
            commands.dialogClick(alice, button(0), (k, type) -> null, chat, ignored -> {});
            assertTrue(dialogs.getLast().contains("unavailable"));
            assertFalse(commands.fullbrightSelected(alice.id()));
            assertTrue(chat.receives(alice.id(), "autoafk"));
            denied.remove("moonbase.command.fullbright");
            commands.dialogClick(alice, "moonbase:menu/open/gameplay", (k, type) -> null, chat, ignored -> {});
            String once = button(0);
            commands.dialogClick(alice, once, (k, type) -> null, chat, ignored -> {});
            commands.dialogClick(alice, once, (k, type) -> null, chat, ignored -> {});
            assertTrue(commands.fullbrightSelected(alice.id()));
            assertTrue(chat.receives(alice.id(), "autoafk"));
            commands.dialogClick(alice, button(1), (k, type) -> null, chat, ignored -> {});
            assertFalse(chat.receives(alice.id(), "autoafk"));
            assertTrue(commands.fullbrightSelected(alice.id()));
            idleMillis = 600_000;
            commands.samplePlayers(null);
            assertFalse(commands.away(alice.id()));
            commands.execute(alice, "afk", new String[]{"on"});
            assertTrue(commands.away(alice.id()));
            chat.close();
            commands.close();
        }
    }

    @Test
    void cyclingRequestRowsKeepTheirOwnAudienceAndRejectInvalidChoices() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            commands.dialogClick(bob, DialogActions.OPEN + "settings", (k, type) -> null, chat, ignored -> {});
            click(commands, chat, bob, "Teleport Settings");
            assertFalse(dialogs.getLast().contains("Send Request"));
            var page = com.google.gson.JsonParser.parseString(dialogs.getLast()).getAsJsonObject();
            assertEquals("none", page.get("after_action").getAsString());
            assertTrue(page.getAsJsonArray("inputs").isEmpty());
            assertFalse(page.toString().contains("Save changes"));
            assertTrue(page.toString().contains("Anyone"));
            assertTrue(page.getAsJsonArray("body").isEmpty());
            assertFalse(page.toString().contains("Trusted visitors"));
            assertTrue(page.getAsJsonArray("actions").asList().stream().map(e -> e.getAsJsonObject())
                    .anyMatch(b -> b.get("label").toString().contains("Confirm before Teleporting")
                            && b.get("tooltip").getAsString().contains("Never auto-accept /tpahere")));
            commands.dialogClick(bob, button(1), (k, type) -> null, chat, ignored -> {});
            for (String label : List.of("Friends", "Group", "Friends or Group", "OFF", "Anyone",
                    "Friends", "Group", "Friends or Group")) {
                commands.dialogClick(bob, button(2), (k, type) -> null, chat, ignored -> {});
                var toggle = com.google.gson.JsonParser.parseString(dialogs.getLast()).getAsJsonObject()
                        .getAsJsonArray("actions").get(2).getAsJsonObject().getAsJsonObject("label")
                        .getAsJsonArray("extra").get(1).getAsJsonObject()
                        .getAsJsonArray("extra").get(0).getAsJsonObject();
                assertEquals(label, toggle.get("text").getAsString());
                assertEquals(label.equals("OFF") ? "red" : "green", toggle.get("color").getAsString());
            }
            var prefs = commands.social.preferences(bob.id()).toCompletableFuture().join();
            assertEquals(RequestAudience.FRIENDS, RequestAudience.read(prefs, "visits"));
            assertEquals(RequestAudience.BOTH, RequestAudience.read(prefs, "summons"));
            chat.execute(bob, "moonbase", new String[]{"settings", "ui", "teleport-settings", "visits", "all"}, UtilityCommands.COMMANDS);
            assertTrue(dialogs.getLast().contains("unavailable"));
            assertEquals(prefs, commands.social.preferences(bob.id()).toCompletableFuture().join());
            commands.social.friendship(alice.id(), bob.id(), Friendship.REQUEST).toCompletableFuture().join();
            commands.social.friendship(bob.id(), alice.id(), Friendship.ACCEPT).toCompletableFuture().join();
            commands.execute(alice, "tpa", new String[]{"Bob"});
            assertTrue(teleports.isEmpty());
            commands.social.friendship(alice.id(), bob.id(), Friendship.REMOVE).toCompletableFuture().join();
            commands.execute(bob, "tpaccept", new String[]{"Alice"});
            assertTrue(teleports.isEmpty());
            chat.close();
            commands.close();
        }
    }

    @Test
    void teleportPickerExcludesSelfAndVanishAndRechecksBothDirections() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            Runnable open = () -> commands.dialogClick(alice, DialogActions.OPEN + "teleport", (k, type) -> null, chat, ignored -> {});
            vanished.add(bob); // Alice can see vanished players, but the picker must still exclude them.
            open.run();
            assertFalse(dialogs.getLast().contains("Bob"));
            assertFalse(dialogs.getLast().contains("Alice"));
            vanished.clear();
            commands.setTeleportPreference(bob, "tptoggle", false);
            open.run();
            assertTrue(dialogs.getLast().contains("Nobody"));
            commands.setTeleportPreference(bob, "tptoggle", true);
            commands.social.setPreferences(bob.id(), RequestAudience.FRIENDS.flags("visits")).toCompletableFuture().join();
            denied.add("moonbase.command.tpahere");
            open.run();
            assertFalse(dialogs.getLast().contains("Bob"));
            denied.remove("moonbase.command.tpahere");
            open.run();
            click(commands, chat, alice, "Bob");
            assertFalse(dialogs.getLast().contains("Ask to Teleport to Them"));
            assertTrue(dialogs.getLast().contains("Ask Them to Teleport to You"));
            commands.setTeleportPreference(bob, "tptoggle", false);
            click(commands, chat, alice, "Ask Them to Teleport to You");
            assertTrue(dialogs.getLast().contains("no longer available"));
            assertTrue(output.stream().noneMatch(line -> line.contains("Request sent")));
            commands.setTeleportPreference(bob, "tptoggle", true);
            commands.social.setPreferences(bob.id(), RequestAudience.ANYONE.flags("visits")).toCompletableFuture().join();
            commands.social.setPreference(alice.id(), "tpconfirm", true).toCompletableFuture().join();
            open.run();
            click(commands, chat, alice, "Bob");
            click(commands, chat, alice, "Ask to Teleport to Them");
            assertTrue(dialogs.getLast().contains("Confirm Teleport"));
            click(commands, chat, alice, "Confirm");
            assertTrue(output.stream().anyMatch(line -> line.contains("Request sent to Bob")));
            chat.close();
            commands.close();
        }
    }

    @Test
    void teleportPagesSortPlayersAndDoNotRetargetStaleButtons() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            for (String name : List.of("Zoe", "tom", "Cora", "Dan", "Iris", "Uma")) {
                online.add(new Player(UUID.randomUUID(), name));
            }
            online.forEach(chat::joined);
            commands.dialogClick(alice, DialogActions.OPEN + "teleport", (k, type) -> null, chat, ignored -> {});
            assertEquals(button(0), button("Bob"));
            assertFalse(dialogs.getLast().contains("Zoe"));
            click(commands, chat, alice, "Next");
            click(commands, chat, alice, "Zoe");
            click(commands, chat, alice, "Back");
            assertTrue(dialogs.getLast().contains("Page 2 of 2"));
            online.set(2, new Player(UUID.randomUUID(), "Zoe"));
            click(commands, chat, alice, "Zoe");
            assertTrue(dialogs.getLast().contains("no longer available"));
            click(commands, chat, alice, "Back");
            click(commands, chat, alice, "Next");
            online.remove(2);
            click(commands, chat, alice, "Refresh");
            assertTrue(dialogs.getLast().contains("Page 1 of 1"));
            chat.close();
            commands.close();
        }
    }

    private List<String> settingTargets(StandaloneChat<Player> chat, String args) {
        var typed = List.of(("settings " + args).split(" "));
        return chat.suggestions(alice, "moonbase", typed, CommandSyntax.slot("moonbase", typed));
    }

    private void friends(StandaloneChat<Player> chat, Player player, String args) {
        chat.execute(player, "friends", args.split(" "), UtilityCommands.COMMANDS);
    }

    private void settings(StandaloneChat<Player> chat, Player player, String args) {
        chat.execute(player, "moonbase", ("settings " + args).split(" "), UtilityCommands.COMMANDS);
    }

    @Test
    void standaloneVoiceAutoJoinDefaultsOnAndPreservesAnOptOut() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            assertTrue(chat.receives(alice.id(), GroupVoice.AUTO_JOIN));
            commands.social.setPreference(alice.id(), GroupVoice.AUTO_JOIN, false).toCompletableFuture().join();
            chat.close();
            var reopened = chat(link, commands());
            assertFalse(reopened.receives(alice.id(), GroupVoice.AUTO_JOIN));
            assertTrue(reopened.receives(bob.id(), GroupVoice.AUTO_JOIN));
        }
    }

    @Test
    void commandsCoverEveryFormAndSaveExplicitAudiencesAndGameplayValues() throws Exception {
        var syntax = CommandSyntax.branches("settings");
        SettingsPanel.FORMS.values().forEach(form -> assertTrue(syntax.keySet().containsAll(form)));
        assertTrue(syntax.keySet().containsAll(SettingsPanel.CYCLES.keySet()));
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            var state = commands.social;
            settings(chat, alice, "voiceautojoin on");
            assertFalse(state.preferences(alice.id()).toCompletableFuture().join().containsKey("voiceautojoin"));
            for (String key : List.of("visits", "summons", "invites", "dmtoggle")) {
                for (var audience : List.of(RequestAudience.FRIENDS, RequestAudience.BOTH, RequestAudience.ANYONE, RequestAudience.GROUP)) {
                    settings(chat, alice, key + " " + audience.id);
                    assertEquals(audience, RequestAudience.read(state.preferences(alice.id()).toCompletableFuture().join(), key));
                }
                settings(chat, alice, key + " off");
                settings(chat, alice, key + " on");
                assertEquals(RequestAudience.GROUP, RequestAudience.read(state.preferences(alice.id()).toCompletableFuture().join(), key));
            }
            assertTrue(state.invitesEnabled(alice.id()).toCompletableFuture().join());
            settings(chat, alice, "timeout 60");
            settings(chat, alice, "threshold 1");
            settings(chat, alice, "personaltime midnight");
            settings(chat, alice, "personalweather rain");
            var prefs = state.preferences(alice.id()).toCompletableFuture().join();
            assertEquals(3600, Gameplay.afkSeconds(prefs, 240));
            assertEquals(1, Gameplay.warning(prefs));
            var view = Gameplay.read(prefs, key -> true, false);
            assertEquals(Gameplay.Time.MIDNIGHT, view.time());
            assertEquals(Gameplay.Weather.RAIN, view.weather());
            for (String bad : List.of("timeout 0", "timeout 61", "threshold 51", "threshold -1", "personalweather storm",
                    "personaltime noon extra", "visits unknown")) settings(chat, alice, bad);
            denied.addAll(List.of("moonbase.settings.durability", "moonbase.command.afk", "moonbase.settings.personalweather",
                    "moonbase.settings.personaltime", "moonbase.settings.teleport"));
            for (String key : List.of("timeout", "threshold", "personaltime", "personalweather")) settings(chat, alice, key + " reset");
            settings(chat, alice, "visits anyone");
            assertEquals(prefs, state.preferences(alice.id()).toCompletableFuture().join());
            denied.clear();
            for (String key : List.of("timeout", "threshold", "personaltime", "personalweather")) settings(chat, alice, key + " reset");
            prefs = state.preferences(alice.id()).toCompletableFuture().join();
            assertEquals(240, Gameplay.afkSeconds(prefs, 240));
            assertEquals(10, Gameplay.warning(prefs));
            assertEquals(Gameplay.DEFAULT, Gameplay.read(prefs, key -> true, false));
            assertTrue(dialogs.isEmpty());
            chat.close();
            commands.close();
        }
    }

    @Test
    void friendsCommandsCheckVisibilityRequestsAndConfirmations() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            var state = commands.social;
            settings(chat, alice, "text");
            assertTrue(clicks.contains("Alice: /moonbase settings friends-settings"));
            assertFalse(clicks.contains("Alice: /moonbase settings friends"));
            settings(chat, alice, "friends add Bob");
            assertTrue(chat.friendTargets(bob, "accept").isEmpty());
            for (String node : List.of("moonbase.settings", "moonbase.settings.friends")) {
                denied.add(node);
                assertFalse(chat.canRun(alice, "friend"));
                assertFalse(chat.childAvailable(alice, "friends"));
                assertTrue(chat.friendTargets(alice, "add").isEmpty());
                chat.execute(alice, "friends", new String[]{"add", "Bob"}, UtilityCommands.COMMANDS);
                denied.remove(node);
                assertTrue(chat.friendTargets(bob, "accept").isEmpty());
            }
            vanished.add(bob);
            assertTrue(chat.friendTargets(alice, "add").isEmpty());
            vanished.clear();
            assertEquals(List.of("Bob"), chat.friendTargets(alice, "add"));
            chat.execute(alice, "friend", new String[]{"add", "Bob"}, UtilityCommands.COMMANDS);
            assertTrue(clicks.contains("Bob: /friends requests"));
            chat.execute(bob, "friends", new String[0], UtilityCommands.COMMANDS);
            assertTrue(output.stream().anyMatch(line -> line.contains("[Requests: 1]") && line.contains("[Sent: 0]")));
            assertTrue(chat.friendTargets(alice, "request").isEmpty());
            assertEquals(List.of("Bob"), chat.friendTargets(alice, "cancel"));
            assertEquals(List.of("Alice"), chat.friendTargets(bob, "accept"));
            chat.execute(bob, "moonbase", new String[]{"friends", "requests"}, UtilityCommands.COMMANDS);
            assertTrue(clicks.contains("Bob: /friends accept " + alice.id()));
            chat.execute(bob, "friends", new String[]{"accept", alice.id().toString()}, UtilityCommands.COMMANDS);
            assertTrue(state.friends(alice.id(), bob.id()).toCompletableFuture().join());
            assertTrue(chat.friendTargets(bob, "decline").isEmpty());
            chat.execute(alice, "friends", new String[0], UtilityCommands.COMMANDS);
            assertTrue(clicks.contains("Alice: /friends available"));
            assertTrue(clicks.contains("Alice: /friends online"));
            assertTrue(clicks.contains("Alice: /friends view " + bob.id()));
            assertTrue(output.contains("Friends · 1 online · 1 total"));

            denied.add(UtilityCommands.VANISH_SEE);
            vanished.add(bob);
            clicks.clear();
            chat.execute(alice, "friend", new String[]{"online"}, UtilityCommands.COMMANDS);
            assertFalse(clicks.contains("Alice: /friends view " + bob.id()));
            assertTrue(output.contains("Friends · 0 online · 1 total"));
            vanished.clear();
            online.remove(bob);
            assertEquals(List.of("Bob"), chat.friendTargets(alice, "view"));
            assertEquals(List.of("Bob"), chat.friendTargets(alice, "trust"));
            chat.execute(alice, "friends", new String[]{"trust", "Bob"}, UtilityCommands.COMMANDS);
            assertEquals(List.of("Bob"), chat.friendTargets(alice, "untrust"));
            assertTrue(chat.friendTargets(alice, "trust").isEmpty());
            chat.execute(alice, "friends", new String[]{"remove", "Bob"}, UtilityCommands.COMMANDS);
            assertTrue(clicks.contains("Alice: /friends remove " + bob.id() + " confirm"));
            assertTrue(state.friends(alice.id(), bob.id()).toCompletableFuture().join());
            chat.execute(alice, "friend", new String[]{"remove", "Bob", "confirm"}, UtilityCommands.COMMANDS);
            assertFalse(state.friends(alice.id(), bob.id()).toCompletableFuture().join());
            assertFalse(commands.teleportPreferences().get(alice.id()).trusted().contains(bob.id()));
            assertTrue(chat.friendTargets(alice, "view").isEmpty());
            assertTrue(chat.friendTargets(alice, "forget").isEmpty());
            assertTrue(dialogs.isEmpty());
            chat.close();
            commands.close();
        }
    }

    @Test
    void friendRequestsAndSettingsPickersUseEligiblePlayersWithoutDialogs() throws Exception {
        configure(utilities("settings-menu.enabled", "false"));
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            var state = commands.social;
            friends(chat, alice, "available");
            assertTrue(clicks.contains("Alice: /friends add " + bob.id()));
            vanished.add(bob);
            friends(chat, alice, "request Bob");
            assertTrue(state.preferences(bob.id()).toCompletableFuture().join().isEmpty());
            vanished.clear();
            settings(chat, bob, "friendrequests off");
            friends(chat, alice, "request Bob");
            assertFalse(Friendship.ListKind.RECEIVED.contains(state.preferences(bob.id()).toCompletableFuture().join(), alice.id()));
            settings(chat, bob, "friendrequests on");
            for (String decision : List.of("cancel", "decline", "accept")) {
                friends(chat, alice, "request Bob");
                friends(chat, bob, "received");
                assertTrue(clicks.contains("Bob: /friends accept " + alice.id()));
                if (decision.equals("cancel")) friends(chat, alice, "cancel Bob");
                else friends(chat, bob, decision + " Alice");
                assertFalse(Friendship.ListKind.RECEIVED.contains(state.preferences(bob.id()).toCompletableFuture().join(), alice.id()));
            }
            assertTrue(state.friends(alice.id(), bob.id()).toCompletableFuture().join());
            settings(chat, bob, "visits off");
            clicks.clear();
            settings(chat, alice, "teleport");
            assertFalse(clicks.contains("Alice: /tpa Bob"));
            assertTrue(clicks.contains("Alice: /tpahere Bob"));
            chat.execute(alice, "group", new String[]{"create", "One"}, UtilityCommands.COMMANDS);
            chat.execute(alice, "group", new String[]{"create", "Two"}, UtilityCommands.COMMANDS);
            assertEquals(List.of("Bob"), settingTargets(chat, "trusted add"));
            settings(chat, alice, "trusted add Bob");
            assertTrue(settingTargets(chat, "trusted add").isEmpty());
            assertEquals(List.of("Bob"), settingTargets(chat, "trusted remove"));
            settings(chat, alice, "trusted remove Bob");
            assertEquals(java.util.Set.of("One", "Two"), java.util.Set.copyOf(settingTargets(chat, "invite")));
            assertEquals(List.of("Bob"), settingTargets(chat, "invite Two send"));
            settings(chat, alice, "invite Two");
            var group = state.groupByName("Two").toCompletableFuture().join().orElseThrow();
            assertTrue(clicks.contains("Alice: /moonbase settings invite " + group.id() + " send " + bob.id()));
            denied.add("moonbase.settings.groups");
            assertTrue(settingTargets(chat, "invite Two send").isEmpty());
            assertTrue(settingTargets(chat, "invite").isEmpty());
            settings(chat, alice, "invite Two send Bob");
            assertTrue(state.invitations(bob.id(), clock.instant()).toCompletableFuture().join().isEmpty());
            denied.remove("moonbase.settings.groups");
            settings(chat, alice, "invite Two send Bob");
            assertEquals(1, state.invitations(bob.id(), clock.instant()).toCompletableFuture().join().size());
            assertEquals("One", state.groupForMember(alice.id()).toCompletableFuture().join().orElseThrow().group().name());
            assertTrue(settingTargets(chat, "invite Two send").isEmpty());
            settings(chat, alice, "groups Two off");
            assertFalse(chat.receives(alice.id(), "group-" + group.id()));
            assertTrue(dialogs.isEmpty());
            chat.close();
            commands.close();
        }
    }

    @Test
    void textModeKeepsSettingsAndTravelConfirmationsInChatAndSurvivesReconnect() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            settings(chat, alice, "textmode on");
            settings(chat, alice, "tpconfirm on");
            chat.close();
            commands.close();
            var reopened = commands();
            var panel = chat(link, reopened);
            clicks.clear();
            settings(panel, alice, "");
            assertTrue(clicks.contains("Alice: /moonbase settings friends-settings"));
            assertFalse(clicks.stream().anyMatch(line -> line.startsWith("Alice: /friend")
                    || line.startsWith("Alice: /moonbase friend") || line.equals("Alice: /moonbase settings friends")));
            reopened.execute(alice, "bed", new String[0]);
            assertTrue(clicks.contains("Alice: /moonbase:bed !confirm"));
            assertTrue(dialogs.isEmpty());
            settings(panel, alice, "textmode off");
            settings(panel, alice, "");
            assertEquals(1, dialogs.size());
            assertEquals(DialogActions.OPEN + "friends", button("Friends"));
            panel.close();
            reopened.close();
        }
    }

    @Test
    void friendsSettingsCanBlockRequestsOrMuteAlertsSeparately() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            commands.dialogClick(bob, DialogActions.OPEN + "settings", (k, type) -> null, chat, ignored -> {});
            click(commands, chat, bob, "Friends Settings");
            click(commands, chat, bob, "Allow Friend Requests");
            assertEquals(Friendship.Result.UNAVAILABLE, commands.social.friendship(alice.id(), bob.id(), Friendship.REQUEST)
                    .toCompletableFuture().join());
            click(commands, chat, bob, "Allow Friend Requests");
            click(commands, chat, bob, "Friend Request Alerts");
            chat.execute(alice, "moonbase", new String[]{"settings", "friendacceptalerts", "off"}, UtilityCommands.COMMANDS);
            commands.dialogClick(alice, DialogActions.OPEN + "friends", (k, type) -> null, chat, ignored -> {});
            click(commands, chat, alice, "Send Friend Request");
            click(commands, chat, alice, "Bob");
            assertTrue(dialogs.getLast().contains("Friend request sent"));
            commands.dialogClick(bob, DialogActions.OPEN + "friends", (k, type) -> null, chat, ignored -> {});
            click(commands, chat, bob, "Friend Requests (1)");
            click(commands, chat, bob, "Alice");
            click(commands, chat, bob, "Accept Request");
            assertTrue(commands.social.friends(alice.id(), bob.id()).toCompletableFuture().join());
            assertFalse(output.stream().anyMatch(line -> line.contains("sent a friend request") || line.contains("accepted your friend request")));
            denied.add("moonbase.settings.friends");
            chat.execute(alice, "moonbase", new String[]{"settings", "friendacceptalerts", "on"}, UtilityCommands.COMMANDS);
            assertFalse(chat.receives(alice.id(), Friendship.ACCEPT_ALERTS));
            chat.close();
            commands.close();
        }
    }

    @Test
    void friendPresenceTogglesAreIndependentOfGeneralNoticesAndRequireAcceptedFriends() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            var state = commands.social;
            assertFalse(chat.receives(alice.id(), Friendship.JOIN_ALERTS));
            assertFalse(chat.receives(alice.id(), Friendship.LEAVE_ALERTS));
            settings(chat, alice, "joins off");
            settings(chat, alice, "leaves off");
            commands.dialogClick(alice, DialogActions.OPEN + "settings", (k, type) -> null, chat, ignored -> {});
            click(commands, chat, alice, "Friends Settings");
            click(commands, chat, alice, "Friend Join Alerts");
            assertTrue(chat.receives(alice.id(), Friendship.JOIN_ALERTS));
            assertFalse(chat.receives(alice.id(), Friendship.LEAVE_ALERTS));
            state.friendship(alice.id(), bob.id(), Friendship.REQUEST).toCompletableFuture().join();
            assertTrue(chat.friendPresence(bob.id(), "Bob", true).isEmpty());
            state.friendship(bob.id(), alice.id(), Friendship.ACCEPT).toCompletableFuture().join();
            assertTrue(chat.friendPresence(bob.id(), "Bob", false).isEmpty());
            assertEquals(java.util.Set.of(alice.id()), chat.friendPresence(bob.id(), "Bob", true));
            assertTrue(addressed.contains("Alice: Your friend Bob joined the game."));
            settings(chat, alice, "friendleavealerts on");
            settings(chat, alice, "friendjoinalerts off");
            assertFalse(chat.receives(alice.id(), "joins"));
            assertFalse(chat.receives(alice.id(), "leaves"));
            assertTrue(chat.friendPresence(bob.id(), "Bob", true).isEmpty());
            assertEquals(java.util.Set.of(alice.id()), chat.friendPresence(bob.id(), "Bob", false));
            assertTrue(addressed.contains("Alice: Your friend Bob left the game."));
            denied.add("moonbase.settings.friends");
            settings(chat, alice, "friendjoinalerts on");
            assertFalse(chat.receives(alice.id(), Friendship.JOIN_ALERTS));
            state.friendship(alice.id(), bob.id(), Friendship.REMOVE).toCompletableFuture().join();
            assertTrue(chat.friendPresence(bob.id(), "Bob", false).isEmpty());
            chat.close();
            commands.close();
        }
    }

    @Test
    void friendPresenceDoesNotRevealVanishAndRequestsRequireConsent() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            vanished.add(bob);
            commands.dialogClick(alice, DialogActions.OPEN + "friends", (k, type) -> null, chat, ignored -> {});
            click(commands, chat, alice, "Send Friend Request");
            assertTrue(dialogs.getLast().contains("Nobody is available"));
            assertFalse(dialogs.getLast().contains("Bob"), "even staff cannot pick a vanished player");
            assertFalse(dialogs.getLast().contains("Alice"));
            vanished.clear();
            click(commands, chat, alice, "Refresh");
            vanished.add(bob);
            click(commands, chat, alice, "Bob");
            assertTrue(dialogs.getLast().contains("no longer available"));
            assertTrue(commands.social.preferences(bob.id()).toCompletableFuture().join().isEmpty());
            denied.add(UtilityCommands.VANISH_SEE);
            vanished.clear();
            click(commands, chat, alice, "Send Friend Request");
            online.set(1, new Player(UUID.randomUUID(), "Bob"));
            click(commands, chat, alice, "Bob");
            assertTrue(dialogs.getLast().contains("no longer available"));
            assertTrue(commands.social.preferences(alice.id()).toCompletableFuture().join().isEmpty());
            online.set(1, bob);
            click(commands, chat, alice, "Send Friend Request");
            click(commands, chat, alice, "Bob");
            assertTrue(dialogs.getLast().contains("Sent Requests (1)"));
            assertFalse(commands.social.friends(alice.id(), bob.id()).toCompletableFuture().join());
            assertEquals(Friendship.Result.CHANGED, commands.social.friendship(bob.id(), alice.id(), Friendship.ACCEPT)
                    .toCompletableFuture().join());
            commands.dialogClick(alice, "moonbase:menu/open/friends", (k, type) -> null, chat, ignored -> {});
            assertTrue(dialogs.getLast().contains("1 online"));
            var page = com.google.gson.JsonParser.parseString(dialogs.getLast()).getAsJsonObject();
            assertTrue(page.getAsJsonArray("inputs").isEmpty());
            var rows = page.getAsJsonArray("actions");
            var friend = rows.get(0).getAsJsonObject().getAsJsonObject("label");
            assertEquals("player", friend.get("object").getAsString());
            var parts = friend.getAsJsonObject("player").getAsJsonArray("id");
            var bytes = java.nio.ByteBuffer.allocate(16);
            parts.forEach(part -> bytes.putInt(part.getAsInt()));
            assertEquals(bob.id(), new UUID(bytes.getLong(0), bytes.getLong(8)));
            assertEquals("Bob: ", friend.getAsJsonArray("extra").get(1).getAsJsonObject().get("text").getAsString());
            var send = rows.get(1).getAsJsonObject().getAsJsonObject("label");
            assertEquals("minecraft:item/feather", send.get("sprite").getAsString());
            assertEquals("Send Friend Request…", send.getAsJsonArray("extra").get(1).getAsJsonObject().get("text").getAsString());
            vanished.add(bob);
            commands.dialogClick(alice, "moonbase:menu/open/friends", (k, type) -> null, chat, ignored -> {});
            assertTrue(dialogs.getLast().contains("0 online"));
            assertTrue(dialogs.getLast().contains("Offline"));
            assertTrue(dialogs.getLast().contains("Bob"));
            chat.close();
            commands.close();
        }
    }

    @Test
    void requestPickerPaginatesAndReturnsToTheSameFriendsPageOnBackAndSubmit() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            for (int i = 0; i < 7; i++) {
                UUID other = UUID.randomUUID();
                commands.social.friendship(alice.id(), other, Friendship.REQUEST).toCompletableFuture().join();
                commands.social.friendship(other, alice.id(), Friendship.ACCEPT).toCompletableFuture().join();
            }
            for (String name : List.of("Zoe", "tom", "Cora", "Dan", "Iris", "Uma")) {
                online.add(new Player(UUID.randomUUID(), name));
            }
            commands.dialogClick(alice, DialogActions.OPEN + "friends", (key, type) -> null, chat, ignored -> {});
            click(commands, chat, alice, "Next");
            click(commands, chat, alice, "Send Friend Request");
            assertEquals(button(0), button("Bob"));
            assertFalse(dialogs.getLast().contains("Zoe"));
            assertFalse(dialogs.getLast().contains("minecraft:text"));
            click(commands, chat, alice, "Next");
            assertTrue(dialogs.getLast().contains("Zoe"));
            click(commands, chat, alice, "Back");
            assertTrue(dialogs.getLast().contains("Previous"));
            assertTrue(dialogs.getLast().contains("Sent Requests (0)"));
            click(commands, chat, alice, "Send Friend Request");
            click(commands, chat, alice, "Next");
            click(commands, chat, alice, "Zoe");
            assertTrue(dialogs.getLast().contains("Previous"));
            assertTrue(dialogs.getLast().contains("Sent Requests (1)"));
            assertEquals(java.util.Set.of(online.get(2).id()), Friendship.ListKind.SENT.players(
                    commands.social.preferences(alice.id()).toCompletableFuture().join()));
            chat.close();
            commands.close();
        }
    }

    @Test
    void friendAutoAcceptIsDirectionalPermissionCheckedAndClearedOnRemoval() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            commands.social.friendship(alice.id(), bob.id(), Friendship.REQUEST).toCompletableFuture().join();
            commands.social.friendship(bob.id(), alice.id(), Friendship.ACCEPT).toCompletableFuture().join();
            var prefs = commands.teleportPreferences();
            java.util.function.Consumer<String> click = id ->
                    commands.dialogClick(alice, id, (key, type) -> null, chat, ignored -> {});
            Runnable open = () -> {
                click.accept("moonbase:menu/open/friends");
                click.accept(button(0));
            };
            open.run();
            assertTrue(dialogs.getLast().contains("Auto-Accept Teleport Requests"));
            denied.add("moonbase.command.tpauto");
            click.accept(button(5));
            assertTrue(prefs.get(alice.id()).trusted().isEmpty());
            open.run();
            assertFalse(dialogs.getLast().contains("Auto-Accept Teleport Requests"));
            denied.remove("moonbase.command.tpauto");
            open.run();
            click.accept(button(5));
            assertTrue(prefs.get(alice.id()).accepts(bob.id(), false));
            assertFalse(prefs.get(alice.id()).accepts(bob.id(), true));
            assertFalse(prefs.get(bob.id()).accepts(alice.id(), false));
            click.accept(button(5));
            assertFalse(prefs.get(alice.id()).accepts(bob.id(), false));
            advance(1500);
            click.accept(button(5));
            prefs.trust(bob.id(), alice.id(), true);
            click.accept(button(6));
            click.accept(button(0));
            assertFalse(commands.social.friends(alice.id(), bob.id()).toCompletableFuture().join());
            assertTrue(prefs.get(alice.id()).trusted().isEmpty());
            assertTrue(prefs.get(bob.id()).trusted().isEmpty());
            chat.close();
            commands.close();
        }
    }

    @Test
    void friendShortcutsRequireTheDestinationSectionEvenOnAnOpenForm() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            commands.social.friendship(alice.id(), bob.id(), Friendship.REQUEST).toCompletableFuture().join();
            commands.social.friendship(bob.id(), alice.id(), Friendship.ACCEPT).toCompletableFuture().join();
            java.util.function.Consumer<String> click = id ->
                    commands.dialogClick(alice, id, (key, type) -> "private text", chat, ignored -> {});
            click.accept(DialogActions.OPEN + "friends");
            click.accept(button(0));
            click.accept(button(0));
            assertTrue(dialogs.getLast().contains("Private Message"));
            denied.addAll(List.of("moonbase.settings.chat", "moonbase.settings.stats",
                    "moonbase.settings.groups", "moonbase.settings.teleport"));
            click.accept(button(0));
            assertTrue(dialogs.getLast().contains("no longer available"));
            assertFalse(addressed.stream().anyMatch(line -> line.contains("private text")));
            click.accept(DialogActions.OPEN + "friends");
            click.accept(button(0));
            var page = dialogs.getLast();
            assertTrue(page.contains("Remove Friend"));
            assertFalse(page.contains("Send Message") || page.contains("Teleport")
                    || page.contains("Invite to Group") || page.contains("View Stats"));
            chat.close();
            commands.close();
        }
    }

    @Test
    void friendActionsRecheckPermissionVisibilityAndFriendshipAtSubmission() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            commands.social.friendship(alice.id(), bob.id(), Friendship.REQUEST).toCompletableFuture().join();
            commands.social.friendship(bob.id(), alice.id(), Friendship.ACCEPT).toCompletableFuture().join();
            denied.addAll(List.of(UtilityCommands.VANISH_SEE, "moonbase.command.profile", "moonbase.command.tpahere"));
            java.util.function.Consumer<String> click = id ->
                    commands.dialogClick(alice, id, (key, type) -> "stale text", chat, ignored -> {});
            Runnable compose = () -> {
                click.accept("moonbase:menu/open/friends");
                click.accept(button(0));
                String page = dialogs.getLast();
                assertTrue(page.contains("Ask to Teleport to Them") && page.contains("Invite to Group"));
                assertFalse(page.contains("View Stats") || page.contains("Ask Them to Teleport to You"));
                click.accept(button(0));
                assertTrue(dialogs.getLast().contains("Private Message"));
            };
            compose.run();
            denied.add("moonbase.command.message");
            click.accept(button(0));
            assertTrue(dialogs.getLast().contains("no longer available"));
            denied.remove("moonbase.command.message");
            compose.run();
            vanished.add(bob);
            click.accept(button(0));
            assertTrue(dialogs.getLast().contains("Offline"));
            click.accept(button(0));
            assertTrue(dialogs.getLast().contains("Remove Friend"));
            assertFalse(dialogs.getLast().contains("Send Message") || dialogs.getLast().contains("Ask to Teleport to Them"));
            assertTrue(dialogs.getLast().contains("Send Mail"));
            assertFalse(dialogs.getLast().contains("View Stats"));
            assertTrue(dialogs.getLast().contains("Auto-Accept Teleport Requests"));
            click.accept(button(2));
            assertTrue(dialogs.getLast().contains("ends the friendship"));
            assertTrue(commands.social.friends(alice.id(), bob.id()).toCompletableFuture().join());
            vanished.clear();
            compose.run();
            commands.social.friendship(bob.id(), alice.id(), Friendship.REMOVE).toCompletableFuture().join();
            click.accept(button(0));
            assertTrue(dialogs.getLast().contains("no longer available"));
            assertFalse(addressed.stream().anyMatch(line -> line.contains("stale text")));
            chat.close();
            commands.close();
        }
    }

    @Test
    void privateMessageIsBoundToOneButtonAndNeverParsedAsACommand() {
        var clicks = new DialogActions(clock);
        String route = "settings ui friends list send " + bob.id();
        String page = new DialogPage("Message", 1, FriendDialogs.view(bob.id()))
                .text("message", "Private message", 256).action("Send", "Send this message.", route + " $(message)").json();
        dialogs.add(clicks.bind(alice.id(), page));
        String send = button(0);
        String text = "/tp  Bob  $5 $(name) café";
        var choice = clicks.take(alice.id(), send, DialogSettings.DEFAULTS, (key, type) -> text);
        assertEquals(text, choice.input());
        assertEquals(List.of("ui", "friends", "list", "send", bob.id().toString()), choice.arguments());
        assertEquals(choice, DialogActions.Selection.parse(choice.encode()));
        assertFalse(choice.toString().contains(text));
        assertNull(clicks.take(alice.id(), send, DialogSettings.DEFAULTS, (key, type) -> text));
        assertNull(DialogActions.Selection.parse(FriendDialogs.view(bob.id()) + "\n" + text));
        for (String invalid : List.of("", "   ", "a".repeat(257), "hi\n/tpa Alice", "hi\tthere")) {
            assertNull(DialogActions.Selection.parse(route + "\n" + invalid));
        }
        dialogs.add(clicks.bind(alice.id(), page));
        assertNull(clicks.take(alice.id(), button(1), DialogSettings.DEFAULTS, (k, t) -> {
            throw new AssertionError("Back read the message");
        }).input());
    }

    @Test
    void passwordSubmissionIsSeparateFromRoutingAndRedactedInDiagnostics() {
        var clicks = new DialogActions(clock);
        String page = new DialogPage("Join", 1, "settings").text("Name", 32).password()
                .action("Join", "Join this group.", "settings ui groups protected $(name) $(password)").json();
        dialogs.add(clicks.bind(alice.id(), page));
        String secret = "dollar$%&!é";
        var choice = clicks.take(alice.id(), button(0), DialogSettings.DEFAULTS,
                (key, type) -> key.equals("password") ? secret : "Clan");
        assertEquals(List.of("ui", "groups", "protected", "Clan"), choice.arguments());
        assertEquals(secret, choice.input());
        assertFalse(choice.toString().contains(secret));
        assertFalse(new dev.tkkr.moonbase.link.BackendActions.Action(Type.DIALOG_CLICK, choice.encode())
                .toString().contains(secret));
        assertEquals(choice, DialogActions.Selection.parse(choice.encode()));
        assertNull(DialogActions.Selection.parse("settings ui friends\n" + secret));
        assertNull(DialogActions.Selection.parse("settings ui groups protected Clan\nbad password"));
        dialogs.add(clicks.bind(alice.id(), page));
        var back = clicks.take(alice.id(), button(1), DialogSettings.DEFAULTS,
                (key, type) -> { throw new AssertionError("Back must not read a password"); });
        assertEquals("settings", back.encode());
    }

    @Test
    void groupInvitePickerBindsTheDisplayedGroupAndRechecksPlayersOnClick() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            var state = commands.social;
            chat.execute(alice, "group", new String[]{"create", "Selected"}, UtilityCommands.COMMANDS);
            chat.execute(alice, "group", new String[]{"create", "Crew"}, UtilityCommands.COMMANDS);
            var crew = state.groupByName("Crew").toCompletableFuture().join().orElseThrow();
            denied.add("moonbase.settings.friends");
            Runnable open = () -> {
                commands.dialogClick(alice, DialogActions.OPEN + "groups", (k, type) -> null, chat, ignored -> {});
                click(commands, chat, alice, "Crew");
                click(commands, chat, alice, "Invite Player");
            };
            vanished.add(bob);
            open.run();
            assertTrue(dialogs.getLast().contains("Nobody is available"));
            assertFalse(dialogs.getLast().contains("Bob"));
            vanished.clear();
            click(commands, chat, alice, "Refresh");
            assertFalse(dialogs.getLast().contains("minecraft:text"));
            online.set(1, new Player(UUID.randomUUID(), "Bob"));
            click(commands, chat, alice, "Bob");
            assertTrue(dialogs.getLast().contains("no longer available"));
            online.set(1, bob);
            open.run();
            state.setInvitesEnabled(bob.id(), false).toCompletableFuture().join();
            click(commands, chat, alice, "Bob");
            assertTrue(dialogs.getLast().contains("not accepting invitations"));
            assertTrue(state.groupInvitees(crew.id(), clock.instant()).toCompletableFuture().join().isEmpty());
            state.setInvitesEnabled(bob.id(), true).toCompletableFuture().join();
            open.run();
            click(commands, chat, alice, "Bob");
            assertTrue(dialogs.getLast().contains("Invitation sent to Bob."));
            assertEquals(java.util.Set.of(bob.id()), state.groupInvitees(crew.id(), clock.instant()).toCompletableFuture().join());
            assertEquals("Selected", state.groupForMember(alice.id()).toCompletableFuture().join().orElseThrow().group().name());
            click(commands, chat, alice, "Invite Player");
            assertTrue(dialogs.getLast().contains("Nobody is available"));
            click(commands, chat, alice, "Back");
            assertTrue(dialogs.getLast().contains("Crew"));
            chat.close();
            commands.close();
        }
    }

    @Test
    void groupPagesBindMembershipAndRecheckRoleAndChannelOwnership() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.joined(bob);
            chat.execute(alice, "moonbase", new String[]{"settings"}, UtilityCommands.COMMANDS);
            assertTrue(dialogs.getLast().contains("moonbase:menu/open/groups"));
            commands.dialogClick(alice, "moonbase:menu/open/groups", (k, type) -> null, chat, ignored -> {});
            commands.dialogClick(alice, button(0), (k, type) -> null, chat, ignored -> {});
            commands.dialogClick(alice, button(0), (k, type) -> k.equals("access") ? "public" : "Crew", chat, ignored -> {});
            var state = commands.social;
            var group = state.groupByName("Crew").toCompletableFuture().join().orElseThrow();
            assertTrue(dialogs.getLast().contains("Banned Players"));
            chat.execute(bob, "group", new String[]{"join", "Crew"}, UtilityCommands.COMMANDS);
            String crew = "settings ui groups " + group.id();
            chat.execute(bob, "moonbase", crew.split(" "), UtilityCommands.COMMANDS);
            assertFalse(dialogs.getLast().contains("Banned Players"));
            chat.execute(bob, "moonbase", (crew + " disband Crew").split(" "), UtilityCommands.COMMANDS);
            assertTrue(dialogs.getLast().contains("no longer available"));
            assertTrue(state.groupByName("Crew").toCompletableFuture().join().isPresent());
            chat.execute(bob, "moonbase", "settings ui channels".split(" "), UtilityCommands.COMMANDS);
            assertTrue(dialogs.getLast().contains("Group · Crew"));
            commands.dialogClick(bob, button(2), (k, type) -> null, chat, ignored -> {});
            assertFalse(chat.receives(bob.id(), "group-" + group.id()));
            String oldButton = button(2);
            chat.execute(alice, "group", new String[]{"create", "Other"}, UtilityCommands.COMMANDS);
            chat.execute(alice, "group", new String[]{"switch", "Other"}, UtilityCommands.COMMANDS);
            String kick = crew + " members KICK " + bob.id() + " confirm";
            denied.add("moonbase.command.group");
            chat.execute(alice, "moonbase", kick.split(" "), UtilityCommands.COMMANDS);
            assertTrue(state.groupMembers(group.id()).toCompletableFuture().join().contains(bob.id()));
            denied.remove("moonbase.command.group");
            chat.execute(alice, "moonbase", kick.split(" "), UtilityCommands.COMMANDS);
            assertFalse(state.groupMembers(group.id()).toCompletableFuture().join().contains(bob.id()));
            assertEquals("Other", state.groupForMember(alice.id()).toCompletableFuture().join().orElseThrow().group().name());
            commands.dialogClick(bob, oldButton, (k, type) -> null, chat, ignored -> {});
            assertTrue(dialogs.getLast().contains("unavailable"));
            assertFalse(chat.receives(bob.id(), "group-" + group.id()));
            chat.close();
            commands.close();
        }
    }

    @Test
    void requestDirectionIsRecheckedAtAcceptanceAndConfirmationPreventsAutomaticSummons() throws Exception {
        configure(utilities("teleport.request-cooldown-seconds", "0"));
        var commands = commands();
        commands.execute(alice, "tpa", new String[]{"Bob"});
        commands.social.setPreference(bob.id(), "visits", false).toCompletableFuture().join();
        commands.execute(bob, "tpaccept", new String[0]);
        assertTrue(teleports.isEmpty());
        commands.execute(alice, "tpa", new String[]{"Bob"});
        assertTrue(output.getLast().contains("disabled"));
        commands.social.setPreference(bob.id(), "tpconfirm", true).toCompletableFuture().join();
        commands.execute(bob, "tpauto", new String[]{"on"});
        commands.execute(alice, "tpahere", new String[]{"Bob"});
        commands.execute(bob, "tpaccept", new String[0]);
        assertTrue(teleports.isEmpty());
        String confirm = button(0);
        commands.dialogClick(bob, confirm, (key, kind) -> null, null, ignored -> {});
        commands.dialogClick(bob, confirm, (key, kind) -> null, null, ignored -> {});
        assertEquals(1, teleports.size());
        commands.social.setPreference(bob.id(), "summons", false).toCompletableFuture().join();
        commands.execute(alice, "tpahere", new String[]{"Bob"});
        assertTrue(output.getLast().contains("disabled"));
    }

    @Test
    void linkedConfirmationDoesNotEnableFullbrightAndStillChecksHomePermission() throws Exception {
        var commands = linkedCommands();
        commands.execute(alice, "sethome", new String[]{"cabin"});
        assertEquals("", commands.teleportAction(alice, Type.PREFERENCES, "1101"));
        assertFalse(commands.fullbrightSelected(alice.id()));
        commands.execute(alice, "home", new String[]{"cabin"});
        String confirm = button(0);
        denied.add("moonbase.command.home");
        commands.dialogClick(alice, confirm, (key, kind) -> null, null, ignored -> {});
        assertTrue(teleports.isEmpty());
        denied.remove("moonbase.command.home");
        commands.execute(alice, "home", new String[]{"cabin"});
        commands.dialogClick(alice, button(0), (key, kind) -> null, null, ignored -> {});
        assertEquals(1, teleports.size());
    }

    @Test
    void fullbrightCommandAndPanelShareTheSameSettingAcrossRestarts() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            denied.add("moonbase.command.fullbright");
            chat.execute(alice, "moonbase", new String[]{"settings", "text"}, UtilityCommands.COMMANDS);
            assertFalse(clicks.contains("Alice: /moonbase settings fullbright on"));
            chat.execute(alice, "moonbase", new String[]{"settings", "fullbright", "on"}, UtilityCommands.COMMANDS);
            assertEquals("You do not have permission to do that.", output.getLast());
            denied.remove("moonbase.command.fullbright");
            commands.execute(alice, "fullbright", new String[0]);
            assertEquals("Fullbright enabled.", output.getLast());
            chat.execute(alice, "moonbase", new String[]{"settings", "text"}, UtilityCommands.COMMANDS);
            assertTrue(clicks.contains("Alice: /moonbase settings fullbright off"));
            commands.disconnected(alice);
            chat.close();
            commands.close();

            var reopened = commands();
            var panel = chat(link, reopened);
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
        var commands = linkedCommands();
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
        assertFalse(commands.receives(alice.id(), "deaths"));
        assertTrue(commands.receives(alice.id(), "advancements"));
        assertTrue(commands.receives(bob.id(), "deaths"));
        assertFalse(commands.receives(bob.id(), "advancements"));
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
        assertFalse(settings.get().overrides("gamemode"));
        assertFalse(settings.get().available("godmode"));
    }

    @Test
    void giveAndItemAllowMultipleStacksAndRejectExcessInsteadOfTruncating() throws Exception {
        var commands = commands();
        commands.execute(alice, "give", new String[]{"Bob", "stone", "128"});
        commands.execute(alice, "i", new String[]{"diamond", "2304"});
        commands.execute(alice, "give", new String[]{"*", "stone", "2305"});
        commands.execute(alice, "item", new String[]{"diamond", "2147483647"});
        assertEquals(List.of("Alice: Giving 128 of minecraft:stone to Bob.",
                "Bob: Alice gave you 128 × minecraft:stone.",
                "Alice: Giving 2304 of minecraft:diamond.",
                "Alice: You can only spawn up to 2304 items at once.",
                "Alice: You can only spawn up to 2304 items at once."), addressed);
    }

    @Test
    void itemSpeedAndRepairLimitsAreEnforced() throws Exception {
        configure(utilities("max-item-amount", "16", "item-blacklist", "bedrock", "max-walk-speed", "4",
                "repair-enchanted", "false"));
        var commands = commands();

        for (String alias : List.of("walkspeed", "wspeed", "speed")) {
            assertTrue(commands.suggestions(alice, alias, List.of()).contains("4"));
            assertFalse(commands.suggestions(alice, alias, List.of()).contains("5"));
        }
        assertEquals(List.of("0", "1", "2", "3", "4"), commands.suggestions(alice, "speed", List.of("walk")));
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
    void invalidTeleportTogglesNeverChangeConsent() throws Exception {
        var commands = commands();
        for (String name : List.of("tpauto", "tptoggle")) {
            String change = name.equals("tpauto") ? "on" : "off";
            commands.execute(alice, name, new String[]{change, "extra"});
            commands.execute(alice, name, new String[]{"Bob", change, "extra"});
            assertEquals(name.equals("tptoggle"), commands.teleportPreference(alice, name));
            assertEquals(name.equals("tptoggle"), commands.teleportPreference(bob, name));
        }
        assertEquals(java.util.Collections.nCopies(4, "Add on or off, or leave it out to toggle the current setting."), output);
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
    void anUnsafeHomeRequiresOneExplicitConfirmationFromTheTraveler() throws Exception {
        var commands = commands();
        commands.execute(alice, "sethome", new String[]{"base"});
        output.clear();
        unsafe.add(position.get());

        commands.execute(alice, "home", new String[]{"base"});

        assertEquals(List.of(), teleports);
        assertEquals("That destination is not safe, and there is no safe place to land near it.", output.getFirst());
        String code = overrideCode(alice);
        commands.execute(bob, "tpunsafe", new String[]{code});
        commands.execute(alice, "tpunsafe", new String[]{"wrong"});
        commands.execute(alice, "tpunsafe", new String[]{code, "Bob"});
        assertTrue(teleports.isEmpty());
        commands.execute(alice, "tpunsafe", new String[]{code});
        commands.execute(alice, "tpunsafe", new String[]{code});
        assertEquals(List.of(position.get()), teleports);
        assertTrue(output.getLast().contains("no longer available"));
    }

    private String overrideCode(Player player) {
        String prefix = player.name() + ": /moonbase:tpunsafe ";
        assertTrue(clicks.getLast().startsWith(prefix), clicks::toString);
        String code = clicks.getLast().substring(prefix.length());
        assertTrue(code.matches("[1-9][0-9]{3}"), code);
        assertTrue(addressed.stream().anyMatch(line -> line.startsWith(player.name() + ": ")
                && line.contains("/tpunsafe " + code + " (30s)")), addressed::toString);
        return code;
    }

    @Test
    void shortCodesCannotReuseAnEarlierWarningDuringItsLifetime() {
        var confirmations = new LandingConfirmations<Player>(clock);
        var codes = new java.util.HashSet<String>();
        for (int i = 0; i < 250; i++) {
            String code = confirmations.offer(alice.id(), alice, () -> {});
            assertTrue(code.matches("[1-9][0-9]{3}"));
            assertTrue(codes.add(code));
            if (i % 2 == 0) assertTrue(confirmations.confirm(alice.id(), alice, code));
        }
    }

    @Test
    void overridesExpireAndCannotFollowChangedHomesOrSurviveLogout() throws Exception {
        var commands = commands();
        unsafe.add(position.get());
        commands.execute(alice, "sethome", new String[]{"base"});
        commands.execute(alice, "home", new String[]{"base"});
        String expired = overrideCode(alice);
        advance(30_000);
        commands.execute(alice, "tpunsafe", new String[]{expired});
        commands.execute(alice, "home", new String[]{"base"});
        String stale = overrideCode(alice);
        commands.disconnected(alice);
        commands.execute(alice, "tpunsafe", new String[]{stale});
        commands.execute(alice, "home", new String[]{"base"});
        String changed = overrideCode(alice);
        position.set(new UtilityCommands.Position("world", 4, 80, 4, 0, 0));
        commands.execute(alice, "sethome", new String[]{"base"});
        commands.execute(alice, "tpunsafe", new String[]{changed});
        assertTrue(teleports.isEmpty());
    }

    @Test
    void confirmingAnUnsafeWarpPreservesWarmupCooldownAndBack() throws Exception {
        configure(utilities("teleport.delay-seconds", "2", "teleport.cooldown-seconds", "30"));
        var commands = commands();
        var spot = position.get();
        unsafe.add(spot);
        commands.execute(alice, "setwarp", new String[]{"base"});
        var start = new UtilityCommands.Position("world", 8, 72, 10, 0, 0);
        position.set(start);
        commands.execute(alice, "warp", new String[]{"base"});
        commands.execute(alice, "tpunsafe", new String[]{overrideCode(alice)});
        assertTrue(teleports.isEmpty());
        advance(2000);
        assertEquals(List.of(spot), teleports);
        assertEquals(start, commands.previous(alice).position());
        commands.execute(alice, "warp", new String[]{"base"});
        assertTrue(output.getLast().contains("wait 30"));
    }

    @Test
    void revokedAccessAndDisabledOverridesAreRespected() throws Exception {
        var commands = commands();
        unsafe.add(position.get());
        commands.execute(alice, "sethome", new String[]{"base"});
        commands.execute(alice, "sharehome", new String[]{"base", "Bob"});
        commands.execute(bob, "sharedhome", new String[]{"Alice", "base"});
        String code = overrideCode(bob);
        commands.execute(alice, "unsharehome", new String[]{"base", "Bob"});
        commands.execute(bob, "tpunsafe", new String[]{code});
        clicks.clear();
        denied.add("moonbase.command.tpunsafe");
        commands.execute(alice, "home", new String[]{"base"});
        assertTrue(clicks.isEmpty());
        assertTrue(teleports.isEmpty());
    }

    @Test
    void unsafeSummonChecksTheTargetAgainAfterConfirmation() throws Exception {
        configure(utilities("teleport.delay-seconds", "1"));
        var commands = commands();
        unsafe.add(position.get());
        commands.execute(alice, "tpahere", new String[]{"Bob"});
        commands.execute(bob, "tpaccept", new String[0]);
        commands.execute(bob, "tpunsafe", new String[]{overrideCode(bob)});
        position.set(new UtilityCommands.Position("another", 1, 64, 2, 0, 0));
        advance(1000);
        assertTrue(teleports.isEmpty());
    }

    @Test
    void aLinkedHomeSendsTheOfferToVelocityAndOnlyAcceptsItsCurrentCode() throws Exception {
        var commands = linkedCommands();
        denied.add("moonbase.command.tpunsafe"); // This permission is registered only on the proxy.
        unsafe.add(position.get());
        commands.execute(alice, "sethome", new String[]{"base"});
        commands.execute(alice, "home", new String[]{"base"});
        commands.execute(alice, "home", new String[]{"base"});
        assertEquals(2, landingNotices.size());
        assertTrue(clicks.isEmpty());
        commands.teleportAction(alice, Type.CONFIRM_LANDING, landingNotices.getFirst());
        commands.teleportAction(bob, Type.CONFIRM_LANDING, landingNotices.getLast());
        assertTrue(teleports.isEmpty());
        commands.teleportAction(alice, Type.CONFIRM_LANDING, landingNotices.getLast());
        commands.teleportAction(alice, Type.CONFIRM_LANDING, landingNotices.getLast());
        assertEquals(List.of(position.get()), teleports);
    }

    @Test
    void linkedLandingRepliesBindTheRetryToTheCheckedSpot() throws Exception {
        var commands = linkedCommands();
        var spot = position.get();
        unsafe.add(spot);
        String target = bob.id() + " ";
        assertEquals("unsafe " + spot.encode(), commands.teleportAction(bob, Type.LANDING, "check"));
        assertEquals("unsafe " + spot.encode(), commands.teleportAction(alice, Type.TELEPORT_SAFE, target + "check"));
        assertTrue(clicks.isEmpty());
        position.set(new UtilityCommands.Position("world", 3, 64, 2, 0, 0));
        assertNull(commands.teleportAction(bob, Type.LANDING, spot.encode()));
        assertNull(commands.teleportAction(alice, Type.TELEPORT_SAFE, target + spot.encode()));
        assertTrue(teleports.isEmpty());
        position.set(spot);
        assertEquals("", commands.teleportAction(bob, Type.LANDING, spot.encode()));
        UUID.fromString(commands.teleportAction(alice, Type.TELEPORT_SAFE, target + spot.encode()));
        assertEquals(List.of(spot), teleports);
    }

    @Test
    void linkedGroupHomesRequireTheSameLocationOnRetry() throws Exception {
        var commands = linkedCommands();
        UUID group = UUID.randomUUID();
        var spot = position.get();
        unsafe.add(spot);
        var save = new GroupHome(group, true, "sethome", "mine").encode();
        var go = new GroupHome(group, false, "home", "mine").encode() + "\n";
        commands.teleportAction(alice, Type.GROUP_HOME, save);
        assertEquals("mine", commands.teleportAction(bob, Type.GROUP_HOME_NAMES, group.toString()));
        assertEquals("", commands.teleportAction(bob, Type.GROUP_HOME_NAMES, UUID.randomUUID().toString()));
        assertEquals("unsafe " + spot.encode(), commands.teleportAction(bob, Type.GROUP_HOME, go + "check"));
        position.set(new UtilityCommands.Position("world", 3, 64, 2, 0, 0));
        commands.teleportAction(alice, Type.GROUP_HOME, save);
        assertEquals("refused", commands.teleportAction(bob, Type.GROUP_HOME, go + spot.encode()));
        assertTrue(teleports.isEmpty());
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
        commands.execute(alice, "tpunsafe", new String[]{overrideCode(alice)});
        assertEquals(List.of(position.get()), teleports);
    }

    @Test
    void sendingAnotherPlayerToAnUnsafeWarpTellsTheSender() throws Exception {
        var commands = commands();
        commands.execute(alice, "setwarp", new String[]{"spot"});
        output.clear();
        unsafe.add(position.get());

        commands.execute(alice, "warp", new String[]{"spot", "Bob"});

        assertEquals(List.of(), teleports);
        assertEquals("There is no safe place for Bob to land at that destination.", output.getLast());
        String code = overrideCode(bob);
        commands.execute(alice, "tpunsafe", new String[]{code});
        assertTrue(teleports.isEmpty());
        commands.execute(bob, "tpunsafe", new String[]{code});
        assertEquals(List.of(position.get()), teleports);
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
        var linked = linkedCommands();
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
        clock.advance(Duration.ofMillis(250));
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

        assertEquals(List.of("Bob"), commands.suggestions(alice, "call", List.of("!confirm")));
        assertEquals(List.of("l:", "d:"), commands.suggestions(alice, "pt", List.of()));
        assertTrue(commands.suggestions(alice, "pt", List.of("heal")).isEmpty());
        denied.add("moonbase.command.exp.change");
        assertEquals(List.of("show", "query"), commands.suggestions(alice, "xp", List.of()));
        denied.add("moonbase.command.heal.others");
        assertEquals(List.of("*"), commands.suggestions(alice, "heal", List.of()));
        denied.add("moonbase.command.heal.all");
        assertTrue(commands.suggestions(alice, "heal", List.of()).isEmpty());
        for (String name : List.of("tp", "tpo")) {
            denied.add("moonbase.command." + name + ".others");
            assertTrue(commands.suggestions(alice, name, List.of("Bob")).isEmpty());
        }
        denied.add("moonbase.command.playtime.others");
        assertEquals(List.of("Alice"), commands.suggestions(alice, "playtime", List.of()));
        assertEquals(List.of("local"), commands.suggestions(alice, "playtime", List.of("Alice")));
    }

    @Test
    void channelSuggestionsRespectSendAccessAndSelectedMembership() throws Exception {
        try (var link = BackendLink.start(settings.get(), MoonbaseLog.NONE)) {
            var commands = commands();
            var chat = chat(link, commands);
            chat.joined(alice);
            chat.execute(alice, "group", new String[]{"create", "One"}, UtilityCommands.COMMANDS);
            chat.execute(alice, "group", new String[]{"create", "Two"}, UtilityCommands.COMMANDS);
            var channel = CommandSyntax.slot("ch", List.of());
            assertEquals(List.of("local", "global", "group", "One", "Two"), chat.suggestions(alice, "ch", List.of(), channel));
            denied.addAll(List.of("moonbase.command.channel.others", "moonbase.bypass.channel_restrictions",
                    "moonbase.channel.group.send", "moonbase.channel.local.send"));
            assertEquals(List.of("global"), chat.suggestions(alice, "ch", List.of(), channel));
            chat.close();
            commands.close();
        }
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
        assertEquals(CommandSyntax.Kind.TARGET, CommandSyntax.slot("tp", List.of("Bob")).kind());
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

    private StandaloneChat<Player> chat(BackendLink link, UtilityCommands<Player> commands) throws Exception {
        return new StandaloneChat<>(platform(), link, directory, clock, ignored -> {}, commands::known, commands);
    }

    private UtilityCommands<Player> linkedCommands() throws Exception {
        return new UtilityCommands<>(platform(), settings::get, directory, true, clock, ignored -> {});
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
                    case "find" -> online.stream().filter(player -> args[0].equals(player.id())
                            || args[0] instanceof String name && name.equalsIgnoreCase(player.name())).findFirst().orElse(null);
                    case "players" -> List.copyOf(online);
                    case "afkChanged" -> {
                        sleepChanges.add(((Player) args[0]).name() + ":" + args[1]);
                        yield null;
                    }
                    case "idleMillis" -> args[0] == alice ? idleMillis : 0L;
                    case "movement" -> args[0] == alice ? movement : Movement.NONE;
                    case "dimension" -> "overworld";
                    case "biome" -> "dark_forest";
                    case "time" -> 18000L;
                    case "gear" -> gear;
                    case "alert" -> {
                        if (args[1] == null) bars.remove((String) args[0]);
                        else bars.put((String) args[0], (Alert.Frame) args[1]);
                        yield null;
                    }
                    case "actionBar" -> { actionBars.add((String) args[1]); yield null; }
                    case "environment" -> { environments.add((Gameplay) args[2]); yield null; }
                    case "stats" -> new PlayerStats(3, 2, 7, 1001, 20);
                    case "canSee" -> args[0] == args[1] || !vanished.contains(args[1])
                            || !denied.contains(UtilityCommands.VANISH_SEE);
                    case "ping" -> args[0] == alice ? 20 : 85;
                    case "allowed" -> !denied.contains((String) args[1]);
                    case "operation" -> true;
                    case "teleport" -> teleports.add((UtilityCommands.Position) args[1]);
                    case "unsafeLanding" -> landingNotices.add((String) args[1]);
                    case "signTarget" -> signTarget;
                    case "closeDialog" -> { closedDialogs++; yield null; }
                    case "dialog" -> dialogs.add((String) args[1]);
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
                    case "bed" -> bed.get();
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
