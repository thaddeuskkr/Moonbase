package dev.tkkr.apolune.link;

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
 * Utility settings a backend applies. {@code vanillaOverrides} names the vanilla commands, such as {@code gamemode},
 * that Apolune's own command replaces for players on this server.
 */
public record BackendSettings(String prefix, boolean utilitiesEnabled, int teleportRequestTimeoutSeconds,
                              Map<String, String> messages, Set<String> vanillaOverrides) {
    public static final int MAX_BYTES = 64 * 1024;
    public static final BackendSettings UNAVAILABLE = new BackendSettings("", false, 60, Map.of());

    public BackendSettings {
        if (teleportRequestTimeoutSeconds < 5 || teleportRequestTimeoutSeconds > 600) {
            throw new IllegalArgumentException("Teleport request timeout must be between 5 and 600 seconds");
        }
        messages = Map.copyOf(messages);
        vanillaOverrides = Set.copyOf(vanillaOverrides);
    }

    public BackendSettings(String prefix, boolean utilitiesEnabled, int teleportRequestTimeoutSeconds,
                           Map<String, String> messages) {
        this(prefix, utilitiesEnabled, teleportRequestTimeoutSeconds, messages, Set.of());
    }

    /** Reports whether Apolune handles {@code command}, a vanilla command name, for players on this server. */
    public boolean overrides(String command) {
        return utilitiesEnabled && vanillaOverrides.contains(command.equals("teleport") ? "tp" : command);
    }

    public byte[] encode() throws IOException {
        Properties values = new Properties();
        values.setProperty("prefix", prefix);
        values.setProperty("utilities-enabled", String.valueOf(utilitiesEnabled));
        values.setProperty("teleport-request-timeout-seconds", Integer.toString(teleportRequestTimeoutSeconds));
        values.setProperty("vanilla-overrides", String.join(",", new TreeSet<>(vanillaOverrides)));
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
        String prefix = values.getProperty("prefix");
        String utilities = values.getProperty("utilities-enabled");
        if (prefix == null || !("true".equals(utilities) || "false".equals(utilities))) {
            throw new IOException("Invalid backend configuration");
        }
        Map<String, String> messages = new HashMap<>();
        for (String key : values.stringPropertyNames()) {
            if (key.startsWith("message.")) {
                messages.put(key.substring("message.".length()), values.getProperty(key));
            }
        }
        try {
            int requestTimeout = Integer.parseInt(values.getProperty("teleport-request-timeout-seconds", "60"));
            Set<String> overrides = new HashSet<>();
            for (String name : values.getProperty("vanilla-overrides", "").split(",")) {
                if (!name.isBlank()) {
                    overrides.add(name.strip().toLowerCase(Locale.ROOT));
                }
            }
            return new BackendSettings(prefix, Boolean.parseBoolean(utilities), requestTimeout, messages, overrides);
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid teleport request timeout", malformed);
        }
    }
}
