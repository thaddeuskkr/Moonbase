package dev.tkkr.moonbase.link;

import dev.tkkr.moonbase.utility.Announcements;
import dev.tkkr.moonbase.utility.CommandAliases;
import dev.tkkr.moonbase.utility.CommandRestrictions;
import dev.tkkr.moonbase.utility.UtilitySettings;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

/**
 * Settings a backend applies. {@code vanillaOverrides} names the vanilla commands, such as {@code gamemode}, that
 * Moonbase's own command replaces for players on this server. Only a standalone backend sends
 * {@code announcements}; Velocity sends a linked network's itself and leaves them disabled here. {@code commands} are the
 * rules for every command on the backend, whichever plugin, mod, or vanilla owns it. Only a standalone backend has
 * {@code aliases}; Velocity runs a linked network's aliases itself.
 */
public record BackendSettings(String prefix, boolean utilitiesEnabled, Map<String, String> messages,
                              Set<String> vanillaOverrides, UtilitySettings utilities, Announcements announcements,
                              CommandRestrictions commands, CommandAliases aliases, boolean relayDeaths,
                              boolean relayAdvancements) {
    public BackendSettings(String prefix, boolean utilitiesEnabled, Map<String, String> messages,
                           Set<String> vanillaOverrides, UtilitySettings utilities, Announcements announcements,
                           CommandRestrictions commands, CommandAliases aliases, boolean relayDeaths) {
        this(prefix, utilitiesEnabled, messages, vanillaOverrides, utilities, announcements, commands, aliases,
                relayDeaths, false);
    }

    public static final int MAX_BYTES = 64 * 1024;
    public static final BackendSettings UNAVAILABLE = new BackendSettings("", false, Map.of());

    public BackendSettings(String prefix, boolean utilitiesEnabled, Map<String, String> messages,
                           Set<String> vanillaOverrides, UtilitySettings utilities, Announcements announcements,
                           CommandRestrictions commands, CommandAliases aliases) {
        this(prefix, utilitiesEnabled, messages, vanillaOverrides, utilities, announcements, commands, aliases, false);
    }

    public BackendSettings {
        messages = Map.copyOf(messages);
        vanillaOverrides = Set.copyOf(vanillaOverrides);
        java.util.Objects.requireNonNull(utilities, "utilities");
        java.util.Objects.requireNonNull(announcements, "announcements");
        java.util.Objects.requireNonNull(commands, "commands");
        java.util.Objects.requireNonNull(aliases, "aliases");
    }

    public BackendSettings(String prefix, boolean utilitiesEnabled, Map<String, String> messages,
                           Set<String> vanillaOverrides, UtilitySettings utilities, Announcements announcements,
                           CommandRestrictions commands) {
        this(prefix, utilitiesEnabled, messages, vanillaOverrides, utilities, announcements, commands,
                CommandAliases.NONE);
    }

    public BackendSettings(String prefix, boolean utilitiesEnabled, Map<String, String> messages,
                           Set<String> vanillaOverrides, UtilitySettings utilities, Announcements announcements) {
        this(prefix, utilitiesEnabled, messages, vanillaOverrides, utilities, announcements, CommandRestrictions.NONE);
    }

    public BackendSettings(String prefix, boolean utilitiesEnabled, Map<String, String> messages,
                           Set<String> vanillaOverrides, UtilitySettings utilities) {
        this(prefix, utilitiesEnabled, messages, vanillaOverrides, utilities, Announcements.DISABLED);
    }

    public BackendSettings(String prefix, boolean utilitiesEnabled, Map<String, String> messages) {
        this(prefix, utilitiesEnabled, messages, Set.of(), UtilitySettings.DEFAULTS);
    }

    /** Reports whether Moonbase handles {@code command}, a vanilla command name, for players on this server. */
    public boolean overrides(String command) {
        return utilitiesEnabled && !utilities.disabled(command)
                && vanillaOverrides.contains(command.equals("teleport") ? "tp" : command);
    }

    /** Reports whether players can use the utility command {@code command} here. Chat commands are never disabled. */
    public boolean available(String command) {
        return !utilities.disabled(command);
    }

    public byte[] encode() throws IOException {
        Properties values = new Properties();
        values.setProperty("prefix", prefix);
        values.setProperty("utilities-enabled", String.valueOf(utilitiesEnabled));
        values.setProperty("vanilla-overrides", String.join(",", new TreeSet<>(vanillaOverrides)));
        if (relayDeaths) {
            values.setProperty("relay-deaths", "true");
        }
        if (relayAdvancements) {
            values.setProperty("relay-advancements", "true");
        }
        utilities.write(values);
        commands.write(values);
        aliases.write(values);
        if (!announcements.equals(Announcements.DISABLED)) {
            announcements.write(values);
        }
        messages.forEach((key, value) -> values.setProperty("message." + key, value));
        var bytes = new ByteArrayOutputStream();
        try (var writer = new OutputStreamWriter(bytes, StandardCharsets.UTF_8)) {
            values.store(writer, null);
        }
        if (bytes.size() > MAX_BYTES) {
            throw new IOException("Backend configuration exceeds " + MAX_BYTES + " bytes");
        }
        return bytes.toByteArray();
    }

    public static BackendSettings decode(byte[] bytes) throws IOException {
        Properties values = new Properties();
        values.load(new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8));
        return fromProperties(values);
    }

    public static BackendSettings fromProperties(Properties values) throws IOException {
        String prefix = values.getProperty("prefix");
        String utilities = values.getProperty("utilities-enabled");
        if (prefix == null || !("true".equals(utilities) || "false".equals(utilities))) {
            throw new IOException("Invalid backend configuration: prefix and utilities-enabled are required");
        }
        Map<String, String> messages = new HashMap<>();
        for (String key : values.stringPropertyNames()) {
            if (key.startsWith("message.")) {
                messages.put(key.substring("message.".length()), values.getProperty(key));
            }
        }
        Set<String> overrides = new HashSet<>();
        for (String name : values.getProperty("vanilla-overrides", "").split(",")) {
            if (!name.isBlank()) {
                overrides.add(name.strip().toLowerCase(Locale.ROOT));
            }
        }
        try {
            return new BackendSettings(prefix, Boolean.parseBoolean(utilities), messages, overrides,
                    UtilitySettings.read(values), Announcements.read(values), CommandRestrictions.read(values),
                    CommandAliases.read(values), Boolean.parseBoolean(values.getProperty("relay-deaths")),
                    Boolean.parseBoolean(values.getProperty("relay-advancements")));
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid backend configuration: " + malformed.getMessage(), malformed);
        }
    }
}
