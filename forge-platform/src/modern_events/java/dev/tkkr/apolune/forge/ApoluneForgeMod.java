package dev.tkkr.apolune.forge;

import dev.tkkr.apolune.link.BackendLink;
import dev.tkkr.apolune.minecraft.MinecraftUtilities;
import dev.tkkr.apolune.minecraft.MinecraftVanish;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraft.server.level.ServerPlayer;

import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.eventbus.api.listener.Priority;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(ApoluneForgeMod.MOD_ID)
public final class ApoluneForgeMod {
    static final String MOD_ID = "apolune";
    private static final Logger LOGGER = LoggerFactory.getLogger("Apolune");

    public ApoluneForgeMod() {
        if (FMLEnvironment.dist != Dist.DEDICATED_SERVER) {
            return;
        }
        ServerStartingEvent.BUS.addListener(event -> MinecraftUtilities.start(event.getServer(), LOGGER::info));
        ServerStoppingEvent.BUS.addListener(event -> MinecraftUtilities.stop());
        RegisterCommandsEvent.BUS.addListener(event -> MinecraftUtilities.register(event.getDispatcher()));
        PlayerEvent.PlayerLoggedInEvent.BUS.addListener(event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                MinecraftVanish.joined(player);
                MinecraftUtilities.joined(player);
            }
        });
        PlayerEvent.PlayerLoggedOutEvent.BUS.addListener(event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                MinecraftVanish.disconnected(player);
                MinecraftUtilities.disconnect(player);
            }
        });
        ServerChatEvent.BUS.addListener(Priority.HIGHEST, (java.util.function.Predicate<ServerChatEvent>) event -> BackendLink.configured());
        ForgePlaceholderBridge.register();
        LOGGER.info("Apolune Forge bridge enabled");
    }
}
