package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.link.BackendSettings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

public final class UtilityDefaults {
    private static final Set<String> PLAYER_COMMANDS = Set.of(
            "tpa", "tpahere", "tpaccept", "tpdeny", "tpacancel", "tpcancel", "tpauto", "tptoggle",
            "home", "sethome", "delhome", "renamehome", "homes", "warp", "warps", "spawn", "back", "bed",
            "rules", "motd", "help", "near", "playtime", "playtimetop", "seen", "ping", "list", "getpos", "depth", "compass",
            "warpinfo", "itemdb", "suicide");

    /** The bundled {@code vanilla-overrides} before {@code help} was added. */
    private static final String SUPERSEDED_OVERRIDES = "gamemode,give,time,weather,clear,xp,enchant,tp,list";

    /** Explanations written above a setting when it is first added to {@code config.properties}. */
    private static final Map<String, String> COMMENTS = Map.ofEntries(
            Map.entry("disabled-commands", "# Comma-separated utility commands players cannot use, such as tpa,near. An alias disables its command."),
            Map.entry("command-restrictions.disabled", "# Commands from any plugin, mod, or vanilla that players cannot use or see, such as help,minecraft:seed.\n"
                    + "# Write them as players type them, with or without the slash, so WorldEdit's brush is //br. help also covers\n"
                    + "# minecraft:help. Grant moonbase.allow.command.<name>, such as moonbase.allow.command.help, to allow one.\n"
                    + "# Operators are allowed unless a permissions plugin denies it. The console and command blocks are not affected."),
            Map.entry("command-restrictions.disabled-plugins", "# Plugins or mods, such as worldedit, whose commands players cannot use or see.\n"
                    + "# Grant moonbase.allow.plugin.<id>, such as moonbase.allow.plugin.worldedit, to allow one. Operators are allowed."),
            Map.entry("command-restrictions.hidden", "# Commands left out of players' command lists and suggestions. Players can still run them.\n"
                    + "# Operators and players with moonbase.bypass.hidden_commands still see them."),
            Map.entry("teleport.request-cooldown-seconds", "# Wait between /tpa, /tpahere, and /tpaall requests. "
                    + "Use 0 to disable. Bypass: moonbase.bypass.tpa_cooldown"),
            Map.entry("teleport.delay-seconds", "# Warmup before /home, /warp, /spawn, /bed, /back, and accepted teleport requests move a player.\n"
                    + "# moonbase.bypass.teleport_delay and moonbase.bypass.teleport_cooldown skip the warmup and cooldown."),
            Map.entry("teleport.safe-landing", "# Check where accepted teleport requests, /home, and /warp land. An unsafe destination moves the\n"
                    + "# player to the nearest safe spot within teleport.safe-landing-radius blocks, or is refused."),
            Map.entry("homes.default-limit", "# Add homes.limit.<tier>=<count> and grant moonbase.homes.<tier> to raise a player's limit.\n"
                    + "# moonbase.homes.unlimited removes it."),
            Map.entry("warps.per-warp-permissions", "# Require moonbase.warps.<name> to use each warp."),
            Map.entry("item-blacklist", "# Comma-separated item IDs that /item and /give refuse, such as bedrock,barrier.\n"
                    + "# moonbase.bypass.item_blacklist ignores the list."),
            Map.entry("motd", "# MiniMessage lines for /motd and /rules. Separate lines with \\n. <name> is the player's name."),
            Map.entry("mail.max-messages", "# Offline mail. mail.expiry-days=0 keeps letters until they are cleared.\n"
                    + "# moonbase.bypass.mail_cooldown skips mail.send-cooldown-seconds."),
            Map.entry("announcements.enabled", "# Scheduled announcements. Add announcements.message.1=..., .2, and so on, sent in number order.\n"
                    + "# Each may set announcements.message.<n>.prefix and .format. Separate lines with \\n.\n"
                    + "# The format shows each line: <prefix> and <message>, plus <player>, <server>, and <online>."));

    private UtilityDefaults() {
    }

    /** Escapes a property value for {@link Properties#load}, keeping MiniMessage and non-ASCII text readable. */
    private static String escape(String value) {
        var escaped = new StringBuilder();
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case ' ' -> escaped.append(index == 0 ? "\\ " : " ");
                default -> escaped.append(character);
            }
        }
        return escaped.toString();
    }

    public static boolean isPublic(String permission) {
        return permission.startsWith("moonbase.command.")
                && PLAYER_COMMANDS.contains(permission.substring("moonbase.command.".length()));
    }

    public static BackendSettings standalone(Path directory) throws IOException {
        if (dev.tkkr.moonbase.link.BackendLink.configured()) {
            return BackendSettings.UNAVAILABLE;
        }
        Path path = directory.resolve("config.properties");
        String current = Files.exists(path) ? Files.readString(path) : "# Standalone Moonbase settings\n";
        Properties parsed = new Properties();
        parsed.load(new java.io.StringReader(current));
        var defaults = new LinkedHashMap<String, String>();
        defaults.put("prefix", "<dark_purple>Moonbase</dark_purple> <gray>»</gray> ");
        defaults.put("utilities-enabled", "true");
        defaults.put("vanilla-overrides", String.join(",", UtilityCommands.VANILLA_OVERRIDES));
        defaults.putAll(UtilitySettings.defaultProperties());
        defaults.putAll(CommandRestrictions.defaultProperties());
        defaults.putAll(Announcements.defaultProperties());
        StringBuilder updated = new StringBuilder(current);
        if (SUPERSEDED_OVERRIDES.equals(parsed.getProperty("vanilla-overrides"))) {
            // Never customised, so it takes the current default, which adds help.
            var line = java.util.regex.Pattern.compile("(?m)^(vanilla-overrides\\s*[=:]\\s*)"
                    + java.util.regex.Pattern.quote(SUPERSEDED_OVERRIDES) + "[ \\t]*$").matcher(updated);
            if (line.find()) {
                updated.replace(line.start(), line.end(),
                        line.group(1) + String.join(",", UtilityCommands.VANILLA_OVERRIDES));
            }
        }
        defaults.forEach((key, value) -> {
            if (!parsed.containsKey(key)) {
                if (!updated.isEmpty() && updated.charAt(updated.length() - 1) != '\n') {
                    updated.append('\n');
                }
                String comment = COMMENTS.get(key);
                if (comment != null) {
                    updated.append(comment).append('\n');
                }
                updated.append(key).append('=').append(escape(value)).append('\n');
            }
        });
        byte[] contents = updated.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        BackendSettings settings;
        try {
            settings = BackendSettings.decode(contents);
        } catch (IOException invalid) {
            throw new IOException("Invalid " + path + ": " + invalid.getMessage(), invalid);
        }
        if (!current.contentEquals(updated)) {
            Files.createDirectories(directory);
            Path temporary = Files.createTempFile(directory, ".moonbase-", ".conf");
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
