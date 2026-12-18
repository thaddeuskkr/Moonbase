package dev.tkkr.moonbase.paper;

import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.utility.DialogPack;
import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;

import java.io.IOException;

public final class MenuBootstrap implements PluginBootstrap {
    @Override
    public void bootstrap(BootstrapContext context) {
        context.getLifecycleManager().registerEventHandler(LifecycleEvents.DATAPACK_DISCOVERY, event -> {
            try {
                var log = new MoonbaseLog(context.getLogger()::info, context.getLogger()::warn);
                var pack = DialogPack.discover(context.getDataDirectory(), log);
                if (pack != null) event.registrar().discoverPack(pack, "settings");
            } catch (IOException | RuntimeException error) {
                context.getLogger().warn("Could not register the Moonbase pause menu", error);
            }
        });
    }
}
