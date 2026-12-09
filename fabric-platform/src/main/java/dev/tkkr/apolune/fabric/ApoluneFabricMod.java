package dev.tkkr.apolune.fabric;

import dev.tkkr.apolune.fabric.forwarding.VelocityForwarding;
import dev.tkkr.apolune.link.BackendLink;
import dev.tkkr.apolune.minecraft.MinecraftUtilities;
import dev.tkkr.apolune.minecraft.MinecraftVanish;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ApoluneFabricMod implements DedicatedServerModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("Apolune");

    @Override
    public void onInitializeServer() {
        VelocityForwarding.register();
        ServerLifecycleEvents.SERVER_STARTING.register(server -> MinecraftUtilities.start(server, LOGGER::info));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> MinecraftUtilities.stop());
        VanillaPermissions.register();
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> MinecraftUtilities.register(dispatcher, FabricCommandChecks::wrap, FabricCommandChecks.arguments()));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            MinecraftVanish.joined(handler.getPlayer());
            MinecraftUtilities.joined(handler.getPlayer());
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            MinecraftVanish.disconnected(handler.getPlayer());
            MinecraftUtilities.disconnect(handler.getPlayer());
        });
        if (BackendLink.configured()) {
            FabricSignedInput.register();
        }
        FabricItemLinkBridge.register();
        FabricCoordinateBridge.register();
        ServerMessageEvents.ALLOW_GAME_MESSAGE.register((server, message, overlay) -> {
            if (!BackendLink.configured() || overlay || !(message.getContents() instanceof TranslatableContents translated)) {
                return true;
            }
            String key = translated.getKey();
            return !key.equals("multiplayer.player.joined")
                    && !key.equals("multiplayer.player.joined.renamed")
                    && !key.equals("multiplayer.player.left");
        });
        LOGGER.info("Apolune Fabric bridge enabled");
    }
}
