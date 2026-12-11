package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.link.BackendCompatibility;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Builds a mod-loader server's compatibility report. A client can only join when it has every modded entry of the
 * registries the server sends it or uses in what it sends: blocks, items, entities, and the like. Each loader checks
 * these when a player joins and disconnects a client that lacks them, so Velocity compares them before a teleport.
 * Data-driven content such as biomes, dimensions, and enchantments reaches clients from the server and is not listed.
 */
final class MinecraftCompatibility {
    private MinecraftCompatibility() {
    }

    private static List<Registry<?>> clientRegistries() {
        return List.of(BuiltInRegistries.BLOCK, BuiltInRegistries.ITEM, BuiltInRegistries.ENTITY_TYPE,
                BuiltInRegistries.FLUID, BuiltInRegistries.BLOCK_ENTITY_TYPE, BuiltInRegistries.MENU,
                BuiltInRegistries.PARTICLE_TYPE, BuiltInRegistries.MOB_EFFECT, BuiltInRegistries.DATA_COMPONENT_TYPE,
                BuiltInRegistries.COMMAND_ARGUMENT_TYPE);
    }

    static BackendCompatibility report(MinecraftServer server, String platform, Function<String, String> modVersion) {
        Map<String, String> content = new TreeMap<>();
        for (Registry<?> registry : clientRegistries()) {
            registry.keySet().forEach(id -> {
                String namespace = id.getNamespace();
                if (!namespace.equals("minecraft") && !content.containsKey(namespace)) {
                    String version = modVersion.apply(namespace);
                    content.put(namespace, version == null ? "" : version);
                }
            });
        }
        return new BackendCompatibility(platform, server.getServerVersion(), content);
    }
}
