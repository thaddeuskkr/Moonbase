package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.config.StandaloneYaml;
import dev.tkkr.moonbase.link.BackendSettings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;

public final class UtilityDefaults {
    private static final Set<String> PLAYER_COMMANDS = Set.of(
            "tpa", "tpahere", "tpaccept", "tpunsafe", "tpdeny", "tpacancel", "tpcancel", "tpauto", "tptoggle",
            "sharehome", "unsharehome", "sharedhomes", "sharedhome",
            "home", "sethome", "delhome", "renamehome", "homes", "warp", "warps", "spawn", "back", "bed",
            "rules", "motd", "help", "near", "afk", "profile", "playtime", "playtimetop", "seen", "ping", "list", "getpos", "depth", "compass", "sit", "nethercoords",
            "warpinfo", "itemdb", "suicide");

    private UtilityDefaults() {
    }

    public static boolean isPublic(String permission) {
        if (permission.startsWith("moonbase.settings.")) {
            return Gameplay.PERMISSIONS.contains(permission.substring("moonbase.settings.".length()));
        }
        return permission.startsWith("moonbase.command.")
                && PLAYER_COMMANDS.contains(permission.substring("moonbase.command.".length()));
    }

    public static BackendSettings standalone(Path directory) throws IOException {
        if (dev.tkkr.moonbase.link.BackendLink.configured()) {
            return BackendSettings.UNAVAILABLE;
        }
        Files.createDirectories(directory);
        Path legacy = directory.resolve("config.properties");
        Properties previous = null;
        if (Files.exists(legacy) && (!Files.exists(directory.resolve("config.yml"))
                || !Files.exists(directory.resolve("messages.yml")))) {
            previous = new Properties();
            try (var reader = Files.newBufferedReader(legacy)) {
                previous.load(reader);
            }
            // Preserve the old standalone prefix even if the original file omitted it.
            previous.putIfAbsent("prefix", "<dark_purple>Moonbase</dark_purple> <gray>»</gray> ");
            if (!Files.exists(directory.resolve("config.yml"))) {
                previous.putIfAbsent("utilities-enabled", "true");
                BackendSettings.fromProperties(previous);
            }
        }

        var files = StandaloneYaml.read(directory, previous);
        BackendSettings settings = BackendSettings.fromProperties(files.values());
        if (!UtilityCommands.VANILLA_OVERRIDES.containsAll(settings.vanillaOverrides())) {
            throw new IOException("utilities.vanilla-overrides must contain only " + UtilityCommands.VANILLA_OVERRIDES);
        }
        // Validate both files before replacing either. An interrupted import can resume with the missing file.
        files.settings().saveIfChanged();
        files.messages().saveIfChanged();
        if (previous != null) {
            Path backup = directory.resolve("config.properties.bak");
            for (int suffix = 1; Files.exists(backup); suffix++) {
                backup = directory.resolve("config.properties.bak." + suffix);
            }
            Files.move(legacy, backup);
        }
        return settings;
    }
}
