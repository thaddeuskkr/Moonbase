package dev.tkkr.moonbase.fabric;

import com.mojang.serialization.JsonOps;
import dev.tkkr.moonbase.placeholder.PlaceholderToken;
import eu.pb4.placeholders.api.Placeholders;
import eu.pb4.placeholders.api.ServerPlaceholderContext;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

final class FabricTextPlaceholders {
    private FabricTextPlaceholders() {
    }

    static String resolve(ServerPlayer player, PlaceholderToken token) {
        Identifier identifier = Identifier.tryParse(token.name());
        if (identifier == null) {
            return null;
        }
        ServerPlaceholderContext context = ServerPlaceholderContext.of(player);
        var result = Placeholders.getServerPlaceholder(identifier) == null
                ? Placeholders.parseCommonPlaceholder(identifier, token.argument(), context)
                : Placeholders.parseServerPlaceholder(identifier, token.argument(), context);
        return result.isValid() ? ComponentSerialization.CODEC.encodeStart(
                player.registryAccess().createSerializationContext(JsonOps.INSTANCE), result.component())
                .result().map(Object::toString).orElse(null) : null;
    }
}
