package dev.tkkr.moonbase.paper;

import dev.tkkr.moonbase.placeholder.MiniPlaceholderResolver;
import dev.tkkr.moonbase.placeholder.PlaceholderToken;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.slf4j.Logger;

final class PaperPlaceholders {
    private final PluginManager plugins;
    private final MiniPlaceholderResolver mini;

    PaperPlaceholders(PluginManager plugins, Logger logger) {
        this.plugins = plugins;
        MiniPlaceholderResolver resolver = null;
        Plugin plugin = plugins.getPlugin("MiniPlaceholders");
        if (plugin != null && plugin.isEnabled()) {
            try {
                resolver = new MiniPlaceholderResolver(plugin.getClass().getClassLoader());
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                logger.warn("Moonbase could not load the MiniPlaceholders API", unavailable);
            }
        }
        this.mini = resolver;
    }

    String resolve(Player player, PlaceholderToken token) {
        return switch (token.provider()) {
            case PAPI -> {
                if (!plugins.isPluginEnabled("PlaceholderAPI")) {
                    yield null;
                }
                String resolved = PlaceholderAPI.setPlaceholders(player, token.text());
                yield token.text().equals(resolved) ? null : resolved;
            }
            case MINI -> mini != null && plugins.isPluginEnabled("MiniPlaceholders")
                    ? mini.resolve(token, player) : null;
            case FABRIC -> null;
        };
    }
}
