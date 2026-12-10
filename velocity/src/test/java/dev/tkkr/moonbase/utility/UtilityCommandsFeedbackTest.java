package dev.tkkr.apolune.utility;

import dev.tkkr.apolune.link.BackendSettings;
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

class UtilityCommandsFeedbackTest {
    private record Player(UUID id, String name) {
    }

    @TempDir Path directory;
    private final Player alice = new Player(UUID.randomUUID(), "Alice");
    private final Player bob = new Player(UUID.randomUUID(), "Bob");
    private final List<String> output = new ArrayList<>();
    private final List<String> addressed = new ArrayList<>();
    private final AtomicReference<UtilityCommands.Position> position =
            new AtomicReference<>(new UtilityCommands.Position("world", 1, 64, 2, 0, 0));

    @Test
    void togglesDescribeTheirOwnSetting() throws Exception {
        var commands = commands();

        commands.execute(alice, "tptoggle", new String[]{"off"});
        commands.execute(alice, "tpauto", new String[]{"on"});

        assertEquals(List.of("You will no longer receive teleport requests.",
                "You are now automatically approving teleport requests."), output);
    }

    @Test
    void changedSettingsReportTheOldAndNewValues() throws Exception {
        var commands = commands();

        commands.execute(alice, "speed", new String[]{"5"});
        commands.execute(alice, "gamemode", new String[]{"c"});

        assertEquals(List.of("Set walking speed from 2 to 5 for Alice.",
                "Set game mode from survival to creative for Alice."), output);
    }

    @Test
    void teleportsAndSavedLocationsNameTheirCoordinates() throws Exception {
        var commands = commands();

        commands.execute(alice, "sethome", new String[]{"base"});
        position.set(new UtilityCommands.Position("world", 5, 70, 6, 0, 0));
        commands.execute(alice, "sethome", new String[]{"base"});
        commands.execute(alice, "tppos", new String[]{"10", "64", "-3"});

        assertEquals(List.of("Home base set to your current location at 1.0, 64.0, 2.0 in world.",
                "Home base moved from 1.0, 64.0, 2.0 in world to 5.0, 70.0, 6.0 in world.",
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
    void teleportRequestsUseTheEssentialsFlow() throws Exception {
        var commands = commands();

        commands.execute(alice, "tpa", new String[]{"Bob"});
        commands.execute(bob, "tpaccept", new String[0]);

        assertEquals(List.of("Alice: Request sent to Bob.", "Alice: To cancel this request, type /tpacancel.",
                "Bob: Alice has requested to teleport to you.", "Bob: To teleport, type /tpaccept.",
                "Bob: To deny this request, type /tpdeny.", "Bob: This request will timeout after 60 seconds.",
                "Bob: Teleport request accepted.", "Alice: Bob accepted your teleport request.",
                "Alice: Teleported you to Bob."), addressed);
    }

    @Test
    void essentialsAliasesImplyTheirArgument() throws Exception {
        var commands = commands();

        commands.execute(alice, "gmc", new String[0]);
        commands.execute(alice, "gmt", new String[0]);
        commands.execute(alice, "fix", new String[0]);

        assertEquals(List.of("Set game mode from survival to creative for Alice.",
                "Set game mode from survival to creative for Alice.",
                "You have successfully repaired your: minecraft:stick."), output);
        assertEquals("clearinventory", UtilityCommands.canonical("clear"));
        assertEquals("list", UtilityCommands.canonical("who"));
    }

    @Test
    void essentialsTargetsReachOtherPlayersByPrefixAndWildcard() throws Exception {
        var commands = commands();

        commands.execute(alice, "heal", new String[]{"bo"});
        commands.execute(alice, "gamemode", new String[]{"creative", "@s"});
        addressed.clear();
        commands.execute(alice, "feed", new String[]{"*"});

        assertEquals(List.of("You have been healed.", "Healed Bob.",
                "Set game mode from survival to creative for Alice."), output.subList(0, 3));
        assertEquals(List.of("Alice: Your appetite was sated.", "Bob: Your appetite was sated.",
                "Alice: You satiated the appetite of Bob."), addressed);
    }

    private UtilityCommands<Player> commands() throws Exception {
        return new UtilityCommands<>(platform(), () -> new BackendSettings("", true, 60, Map.of()), directory,
                false, Clock.systemUTC(), ignored -> {});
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
                    case "allowed", "teleport", "operation", "gameplay", "ability" -> true;
                    case "position" -> position.get();
                    case "world" -> position.get();
                    case "itemId" -> ((String) args[1]).isEmpty() ? "minecraft:stick" : "minecraft:" + args[1];
                    case "current" -> switch ((String) args[1]) {
                        case "walkspeed" -> "2";
                        case "gamemode" -> "survival";
                        default -> null;
                    };
                    case "message" -> {
                        String text = ((String) args[2]).replaceAll("</?(green|yellow|red|gray)>", "");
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
