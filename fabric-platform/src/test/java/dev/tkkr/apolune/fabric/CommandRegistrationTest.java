package dev.tkkr.apolune.fabric;

import com.mojang.brigadier.CommandDispatcher;
import dev.tkkr.apolune.minecraft.MinecraftUtilities;
import dev.tkkr.apolune.utility.ChatCommandNames;
import dev.tkkr.apolune.utility.UtilityCommands;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class CommandRegistrationTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void exposesStandaloneCommandsWithoutReplacingVanillaRoots() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        var vanillaTeleport = dispatcher.register(Commands.literal("tp").executes(context -> 42));
        MinecraftUtilities.register(dispatcher, FabricCommandChecks::wrap, FabricCommandChecks.arguments(), false);

        assertSame(vanillaTeleport, dispatcher.getRoot().getChild("tp"));
        for (String name : UtilityCommands.backendCommands(false)) {
            assertNotNull(dispatcher.getRoot().getChild("apolune:" + name), name);
            assertNotNull(dispatcher.getRoot().getChild(name), name);
        }
    }

    @Test
    void linkedBackendsExposeOnlyBackendOwnedCommands() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        MinecraftUtilities.register(dispatcher, FabricCommandChecks::wrap, FabricCommandChecks.arguments(), true);

        for (String name : UtilityCommands.COMMANDS) {
            var command = dispatcher.getRoot().getChild("apolune:" + name);
            if (UtilityCommands.PROXY_COMMANDS.contains(name) || UtilityCommands.NETWORK_ACTIVITY_COMMANDS.contains(name)) {
                assertNull(command, name);
            } else {
                assertNotNull(command, name);
            }
        }
        for (String name : ChatCommandNames.COMMANDS) {
            assertNull(dispatcher.getRoot().getChild("apolune:" + name), name);
        }
    }
}
