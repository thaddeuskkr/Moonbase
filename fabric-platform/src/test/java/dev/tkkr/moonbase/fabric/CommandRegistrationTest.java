package dev.tkkr.moonbase.fabric;

import com.mojang.brigadier.CommandDispatcher;
import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import dev.tkkr.moonbase.utility.ChatCommandNames;
import dev.tkkr.moonbase.utility.UtilityCommands;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandRegistrationTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void replacesOverridableVanillaRootsAndKeepsVanillaUnderTheMinecraftNamespace() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        var vanillaTeleport = dispatcher.register(Commands.literal("tp").executes(context -> 42));
        var vanillaSay = dispatcher.register(Commands.literal("say").executes(context -> 7));
        MinecraftUtilities.register(dispatcher, FabricCommandChecks::wrap, FabricCommandChecks.arguments(), false);

        assertNotSame(vanillaTeleport, dispatcher.getRoot().getChild("tp"));
        assertNotNull(dispatcher.getRoot().getChild("tp").getChild("args"));
        assertEquals(42, dispatcher.execute("minecraft:tp", null));
        assertSame(vanillaSay, dispatcher.getRoot().getChild("say"));
        assertNull(dispatcher.getRoot().getChild("minecraft:say"));
        for (String name : UtilityCommands.backendCommands(false)) {
            assertNotNull(dispatcher.getRoot().getChild("moonbase:" + name), name);
            assertNotNull(dispatcher.getRoot().getChild(name), name);
        }
    }

    @Test
    void commandsNameTheirArgumentsAndKeepTheVanillaBranch() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        dispatcher.register(Commands.literal("weather").executes(context -> 1));
        MinecraftUtilities.register(dispatcher, FabricCommandChecks::wrap, FabricCommandChecks.arguments(), false);

        assertNotNull(dispatcher.getRoot().getChild("god").getChild("player"));
        assertNotNull(dispatcher.getRoot().getChild("moonbase:gamemode").getChild("mode").getChild("player"));
        assertNotNull(dispatcher.getRoot().getChild("weather").getChild("type").getChild("seconds"));
        assertNotNull(dispatcher.getRoot().getChild("weather").getChild("args"));
        assertTrue(dispatcher.getRoot().getChild("hat").getChildren().isEmpty());
    }

    @Test
    void linkedBackendsExposeOnlyBackendOwnedCommands() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        MinecraftUtilities.register(dispatcher, FabricCommandChecks::wrap, FabricCommandChecks.arguments(), true);

        for (String name : UtilityCommands.COMMANDS) {
            var command = dispatcher.getRoot().getChild("moonbase:" + name);
            if (UtilityCommands.PROXY_COMMANDS.contains(name) || UtilityCommands.NETWORK_ACTIVITY_COMMANDS.contains(name)) {
                assertNull(command, name);
            } else {
                assertNotNull(command, name);
            }
        }
        for (String name : ChatCommandNames.COMMANDS) {
            assertNull(dispatcher.getRoot().getChild("moonbase:" + name), name);
        }
    }
}
