package dev.tkkr.moonbase.forge;

import dev.tkkr.moonbase.link.BackendLink;
import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import dev.tkkr.moonbase.minecraft.forwarding.ModernForwarding;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickBlock;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraft.server.level.ServerPlayer;

import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.eventbus.api.listener.Priority;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraft.world.InteractionHand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(MoonbaseForgeMod.MOD_ID)
public final class MoonbaseForgeMod {
    static final String MOD_ID = "moonbase";
    private static final Logger LOGGER = LoggerFactory.getLogger("Moonbase");

    public MoonbaseForgeMod() {
        if (FMLEnvironment.dist != Dist.DEDICATED_SERVER) {
            return;
        }
        ServerStartingEvent.BUS.addListener(event -> {
            if (net.minecraftforge.fml.ModList.getModContainerById("pcf").isEmpty()) {
                ModernForwarding.enable();
            }
            MinecraftUtilities.start(event.getServer(), LOGGER, "forge",
                    id -> net.minecraftforge.fml.ModList.getModContainerById(id)
                            .map(mod -> mod.getModInfo().getVersion().toString()).orElse(null),
                    MoonbaseForgeMod::modsOf, ForgePlaceholderBridge::sendAction, (player, hit) -> {
                        var click = new RightClickBlock(player, InteractionHand.MAIN_HAND, hit.getBlockPos(), hit);
                        return !RightClickBlock.BUS.post(click) && !click.getUseBlock().isDenied();
                    });
        });
        ServerStoppingEvent.BUS.addListener(event -> MinecraftUtilities.stop());
        RegisterCommandsEvent.BUS.addListener(event -> MinecraftUtilities.register(event.getDispatcher()));
        PlayerEvent.PlayerLoggedInEvent.BUS.addListener(event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                MinecraftUtilities.joined(player);
            }
        });
        PlayerEvent.PlayerLoggedOutEvent.BUS.addListener(event -> {
            if (event.getEntity() instanceof ServerPlayer player) {
                MinecraftUtilities.disconnect(player);
            }
        });
        ServerChatEvent.BUS.addListener(Priority.HIGHEST, (java.util.function.Predicate<ServerChatEvent>) event -> BackendLink.configured());
        ForgePlaceholderBridge.register();
        LOGGER.info("Moonbase Forge bridge enabled");
    }

    /** The mods in the jar a class was loaded from, matched by the jar's module name. */
    private static java.util.Collection<String> modsOf(Class<?> type) {
        String module = type.getModule().getName();
        if (module == null) {
            return java.util.List.of();
        }
        return net.minecraftforge.fml.ModList.getMods().stream()
                .filter(mod -> module.equals(mod.getOwningFile().moduleName()))
                .map(net.minecraftforge.forgespi.language.IModInfo::getModId).toList();
    }
}
