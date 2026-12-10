package dev.tkkr.apolune.fabric;

import dev.tkkr.apolune.placeholder.MiniPlaceholderResolver;
import dev.tkkr.apolune.placeholder.PlaceholderToken;
import net.kyori.adventure.audience.Audience;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.LoggerFactory;

import java.util.function.BiFunction;

final class FabricMiniPlaceholders {
    private FabricMiniPlaceholders() {
    }

    static BiFunction<ServerPlayer, PlaceholderToken, String> load() {
        try {
            MiniPlaceholderResolver resolver = new MiniPlaceholderResolver(FabricMiniPlaceholders.class.getClassLoader());
            return (player, token) -> player instanceof Audience audience ? resolver.resolve(token, audience) : null;
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            LoggerFactory.getLogger("Apolune").warn("Apolune could not load the MiniPlaceholders API", unavailable);
            return null;
        }
    }
}
