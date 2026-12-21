package dev.tkkr.moonbase.neoforge;

import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import dev.tkkr.moonbase.minecraft.forwarding.ModernForwarding;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.minecraft.world.InteractionHand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(value = "moonbase", dist = Dist.DEDICATED_SERVER)
public final class MoonbaseNeoForgeMod {
    private static final Logger LOGGER = LoggerFactory.getLogger("Moonbase");

    public MoonbaseNeoForgeMod() {
        ModernForwarding.enable();

        NeoForge.EVENT_BUS.addListener(this::start);
        NeoForge.EVENT_BUS.addListener(this::stop);
        NeoForge.EVENT_BUS.addListener(this::chat);
        NeoForge.EVENT_BUS.addListener(this::commands);
        NeoForge.EVENT_BUS.addListener(this::join);
        NeoForge.EVENT_BUS.addListener(this::quit);
    }

    private void start(ServerStartingEvent event) {
        MinecraftUtilities.start(event.getServer(), LOGGER, "neoforge",
                id -> net.neoforged.fml.ModList.get().getModContainerById(id)
                        .map(mod -> mod.getModInfo().getVersion().toString()).orElse(null),
                MoonbaseNeoForgeMod::modsOf, NeoForgeProxyPayload::sendAction, (player, hit) -> {
                    var click = net.neoforged.neoforge.common.CommonHooks.onRightClickBlock(
                            player, InteractionHand.MAIN_HAND, hit.getBlockPos(), hit);
                    return !click.isCanceled() && !click.getUseBlock().isFalse();
                });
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
            MinecraftUtilities.joined(player);
        }
    }

    private void quit(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MinecraftUtilities.disconnect(player);
        }
    }


    /** The mods in the jar that contains a class. A lambda's class belongs to the class that defines the lambda. */
    private static java.util.Collection<String> modsOf(Class<?> type) {
        Class<?> host = type.isHidden() ? type.getNestHost() : type;
        String resource = host.getName().replace('.', '/') + ".class";
        return net.neoforged.fml.ModList.get().getModFiles().stream()
                .filter(file -> file.getFile().getContents().containsFile(resource))
                .flatMap(file -> file.getMods().stream())
                .map(net.neoforged.neoforgespi.language.IModInfo::getModId).toList();
    }
}
