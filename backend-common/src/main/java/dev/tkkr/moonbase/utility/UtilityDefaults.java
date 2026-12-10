package dev.tkkr.apolune.utility;

import dev.tkkr.apolune.link.BackendSettings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Properties;
import java.util.Set;

public final class UtilityDefaults {
    private static final Set<String> PLAYER_COMMANDS = Set.of(
            "tpa", "tpahere", "tpaccept", "tpdeny", "tpacancel", "tpcancel", "tpauto", "tptoggle",
            "home", "sethome", "delhome", "renamehome", "homes", "warp", "warps", "spawn", "back", "bed",
            "rules", "motd", "near", "playtime", "seen", "ping", "list", "getpos", "depth", "compass", "warpinfo", "itemdb");

    private UtilityDefaults() {
    }

    public static boolean isPublic(String permission) {
        return permission.startsWith("apolune.command.")
                && PLAYER_COMMANDS.contains(permission.substring("apolune.command.".length()));
    }

    public static BackendSettings standalone(Path directory) throws IOException {
        if (dev.tkkr.apolune.link.BackendLink.configured()) {
            return BackendSettings.UNAVAILABLE;
        }
        Path path = directory.resolve("config.properties");
        String current = Files.exists(path) ? Files.readString(path) : "# Standalone Apolune settings\n";
        Properties parsed = new Properties();
        parsed.load(new java.io.StringReader(current));
        var defaults = new LinkedHashMap<String, String>();
        defaults.put("prefix", "<dark_purple>Apolune</dark_purple> <gray>»</gray> ");
        defaults.put("utilities-enabled", "true");
        defaults.put("teleport-request-timeout-seconds", "60");
        defaults.put("vanilla-overrides", String.join(",", UtilityCommands.VANILLA_OVERRIDES));
        StringBuilder updated = new StringBuilder(current);
        defaults.forEach((key, value) -> {
            if (!parsed.containsKey(key)) {
                if (!updated.isEmpty() && updated.charAt(updated.length() - 1) != '\n') {
                    updated.append('\n');
                }
                updated.append(key).append('=').append(value).append('\n');
            }
        });
        byte[] contents = updated.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        BackendSettings settings = BackendSettings.decode(contents);
        if (!current.contentEquals(updated)) {
            Files.createDirectories(directory);
            Path temporary = Files.createTempFile(directory, ".apolune-", ".conf");
            try {
                Files.write(temporary, contents);
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
        return settings;
    }
}
