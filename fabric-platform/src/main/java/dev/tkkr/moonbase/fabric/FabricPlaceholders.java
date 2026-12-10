package dev.tkkr.moonbase.fabric;

import dev.tkkr.moonbase.placeholder.PlaceholderProtocol;
import dev.tkkr.moonbase.placeholder.PlaceholderToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.function.BiFunction;

final class FabricPlaceholders {
    private final boolean textPlaceholderApi = FabricLoader.getInstance().isModLoaded("placeholder-api");
    private final BiFunction<ServerPlayer, PlaceholderToken, String> mini =
            FabricLoader.getInstance().isModLoaded("miniplaceholders") ? FabricMiniPlaceholders.load() : null;

    byte[] resolve(ServerPlayer player, byte[] request) {
        try {
            return PlaceholderProtocol.resolve(request, token -> switch (token.provider()) {
                case FABRIC -> textPlaceholderApi ? FabricTextPlaceholders.resolve(player, token) : null;
                case MINI -> mini == null ? null : mini.apply(player, token);
                case PAPI -> null;
            });
        } catch (IOException malformedRequest) {
            return null;
        }
    }
}
