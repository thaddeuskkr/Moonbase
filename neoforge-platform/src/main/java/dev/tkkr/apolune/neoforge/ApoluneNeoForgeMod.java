package dev.tkkr.apolune.neoforge;

import dev.tkkr.apolune.link.BackendLink;
import dev.tkkr.apolune.minecraft.MinecraftUtilities;
import dev.tkkr.apolune.minecraft.MinecraftVanish;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(value = "apolune", dist = Dist.DEDICATED_SERVER)
public final class ApoluneNeoForgeMod {
    private static final Logger LOGGER = LoggerFactory.getLogger("Apolune");

    public ApoluneNeoForgeMod() {
        NeoForgeForwarding.validate();

        NeoForge.EVENT_BUS.addListener(this::start);
        NeoForge.EVENT_BUS.addListener(this::stop);
        NeoForge.EVENT_BUS.addListener(this::chat);
        NeoForge.EVENT_BUS.addListener(this::commands);
        NeoForge.EVENT_BUS.addListener(this::join);
        NeoForge.EVENT_BUS.addListener(this::quit);
    }

    private void start(ServerStartingEvent event) {
        MinecraftUtilities.start(event.getServer(), LOGGER::info);
    }

    private void stop(ServerStoppingEvent event) {
        MinecraftUtilities.stop();
    }

    private void chat(ServerChatEvent event) {
        if (BackendLink.configured()) {
            event.setCanceled(true);
        }
    }

    private void commands(RegisterCommandsEvent event) {
        MinecraftUtilities.register(event.getDispatcher());
    }

    private void join(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MinecraftVanish.joined(player);
            MinecraftUtilities.joined(player);
        }
    }

    private void quit(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MinecraftVanish.disconnected(player);
            MinecraftUtilities.disconnect(player);
        }
    }

}
