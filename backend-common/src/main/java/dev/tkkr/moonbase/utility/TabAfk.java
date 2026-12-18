package dev.tkkr.moonbase.utility;

import me.neznamy.tab.api.TabAPI;
import me.neznamy.tab.api.event.EventHandler;
import me.neznamy.tab.api.event.plugin.TabLoadEvent;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** TAB owns the actual prefix and can combine this with its existing LuckPerms formatting. */
public final class TabAfk {
    private static final String PLACEHOLDER = "%moonbase_afk%";

    private TabAfk() { }

    public static Runnable register(Predicate<UUID> away, Consumer<String> warn) {
        try {
            TabAPI tab = TabAPI.getInstance();
            var bus = tab.getEventBus();
            EventHandler<TabLoadEvent> handler = ignored -> install(TabAPI.getInstance(), away);
            install(tab, away);
            bus.register(TabLoadEvent.class, handler);
            return () -> {
                try {
                    bus.unregister(handler);
                    TabAPI.getInstance().getPlaceholderManager().unregisterPlaceholder(PLACEHOLDER);
                } catch (IllegalStateException discarded) {
                    // Velocity can stop TAB first. Its placeholder manager is already gone then.
                } catch (RuntimeException | LinkageError unavailable) {
                    warn.accept("Could not remove TAB AFK placeholder: " + unavailable.getMessage());
                }
            };
        } catch (RuntimeException | LinkageError unavailable) {
            warn.accept("Could not register TAB AFK placeholder: " + unavailable.getMessage());
            return () -> { };
        }
    }

    private static void install(TabAPI tab, Predicate<UUID> away) {
        tab.getPlaceholderManager().registerPlayerPlaceholder(PLACEHOLDER, 500,
                player -> away.test(player.getUniqueId()) ? "&7[AFK]&r " : "");
    }
}
