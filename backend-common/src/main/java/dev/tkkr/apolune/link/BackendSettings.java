package dev.tkkr.apolune.link;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

public record BackendSettings(String prefix, boolean utilitiesEnabled, int teleportRequestTimeoutSeconds, Map<String, String> messages) {
    public static final int MAX_BYTES = 64 * 1024;
    public static final BackendSettings UNAVAILABLE = new BackendSettings("", false, 60, Map.of());

    public BackendSettings {
        if (teleportRequestTimeoutSeconds < 5 || teleportRequestTimeoutSeconds > 600) {
            throw new IllegalArgumentException("Teleport request timeout must be between 5 and 600 seconds");
        }
        messages = Map.copyOf(messages);
    }

    public byte[] encode() throws IOException {
        Properties values = new Properties();
        values.setProperty("prefix", prefix);
        values.setProperty("utilities-enabled", String.valueOf(utilitiesEnabled));
        values.setProperty("teleport-request-timeout-seconds", Integer.toString(teleportRequestTimeoutSeconds));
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
            return new BackendSettings(prefix, Boolean.parseBoolean(utilities), requestTimeout, messages);
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid teleport request timeout", malformed);
        }
    }
}
