package dev.tkkr.moonbase.fabric;

import dev.tkkr.moonbase.fabric.forwarding.VelocityForwarding;
import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MoonbaseFabricMod implements DedicatedServerModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("Moonbase");

    @Override
    public void onInitializeServer() {
        VelocityForwarding.register();
        ServerLifecycleEvents.SERVER_STARTING.register(server -> MinecraftUtilities.start(server, LOGGER, "fabric",
                id -> net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer(id)
                        .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse(null),
                FabricModOwners::of, FabricSignedInput::send,
                (player, hit) -> net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker()
                        .interact(player, player.level(), InteractionHand.MAIN_HAND, hit) == net.minecraft.world.InteractionResult.PASS));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> MinecraftUtilities.stop());
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> MinecraftUtilities.register(dispatcher, FabricCommandChecks::wrap, FabricCommandChecks.arguments()));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            MinecraftUtilities.joined(handler.getPlayer());
        });
        if (BackendLink.configured()) {
            FabricSignedInput.register();
        }
        FabricItemLinkBridge.register();
        FabricCoordinateBridge.register();
        ServerMessageEvents.ALLOW_GAME_MESSAGE.register((server, message, overlay) -> {
            if (overlay || !(message.getContents() instanceof TranslatableContents translated)) {
                return true;
            }
            if (MinecraftVanish.hideAnnouncement(server, message)) {
                return false;
            }
            if (!BackendLink.configured()) {
                return !MinecraftVanish.suppressed(message);
            }
            String key = translated.getKey();
            return !key.equals("multiplayer.player.joined")
                    && !key.equals("multiplayer.player.joined.renamed")
                    && !key.equals("multiplayer.player.left");
        });
        LOGGER.info("Moonbase Fabric bridge enabled");
    }
}
