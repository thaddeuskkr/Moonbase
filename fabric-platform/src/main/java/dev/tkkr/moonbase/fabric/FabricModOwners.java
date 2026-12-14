package dev.tkkr.moonbase.fabric;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import java.nio.file.Path;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Finds the Fabric mods that a class belongs to, by matching the jar it was loaded from to each mod's jar. */
final class FabricModOwners {
    private static volatile Map<Path, List<String>> jars;

    private FabricModOwners() {
    }

    static Collection<String> of(Class<?> type) {
        Path jar = location(type);
        return jar == null ? List.of() : index().getOrDefault(jar, List.of());
    }

    private static Map<Path, List<String>> index() {
        Map<Path, List<String>> current = jars;
        if (current == null) {
            current = new HashMap<>();
            for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
                try {
                    for (Path path : mod.getOrigin().getPaths()) {
                        current.computeIfAbsent(normalize(path), ignored -> new ArrayList<>())
                                .add(mod.getMetadata().getId());
                    }
                } catch (UnsupportedOperationException nested) {
                    // A mod nested in another mod's jar has no path of its own.
                }
            }
            jars = current;
        }
        return current;
    }

    private static Path location(Class<?> type) {
        try {
            CodeSource source = type.getProtectionDomain().getCodeSource();
            return source == null || source.getLocation() == null ? null : normalize(Path.of(source.getLocation().toURI()));
        } catch (Exception unavailable) {
            return null;
        }
    }

    private static Path normalize(Path path) {
        return path.toAbsolutePath().normalize();
    }
}
