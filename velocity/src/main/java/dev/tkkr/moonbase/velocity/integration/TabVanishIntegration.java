package dev.tkkr.moonbase.velocity.integration;

import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.velocity.link.NetworkUtilities;
import me.neznamy.tab.api.TabPlayer;
import me.neznamy.tab.api.integration.VanishIntegration;

public final class TabVanishIntegration extends VanishIntegration {
    private final ProxyServer proxy;
    private final NetworkUtilities utilities;

    private TabVanishIntegration(ProxyServer proxy, NetworkUtilities utilities) {
        super("Moonbase");
        this.proxy = proxy;
        this.utilities = utilities;
    }

    public static Runnable register(ProxyServer proxy, NetworkUtilities utilities) {
        var integration = new TabVanishIntegration(proxy, utilities);
        integration.register();
        return integration::unregister;
    }

    @Override
    public boolean isVanished(TabPlayer player) {
        return proxy.getPlayer(player.getUniqueId()).map(utilities::hidden).orElse(false);
    }

    @Override
    public boolean canSee(TabPlayer viewer, TabPlayer target) {
        if (viewer.getUniqueId().equals(target.getUniqueId()) || !isVanished(target)) {
            return true;
        }
        return proxy.getPlayer(viewer.getUniqueId())
                .map(player -> player.hasPermission("tab.seevanished") || player.hasPermission(dev.tkkr.moonbase.utility.UtilityCommands.VANISH_SEE))
                .orElse(false);
    }
}
