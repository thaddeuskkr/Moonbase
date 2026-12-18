package dev.tkkr.moonbase.link;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.TreeMap;

/**
 * What a client needs to join a linked backend, reported to Velocity with each configuration request so Velocity can
 * refuse a teleport the player's client could not complete. Velocity checks the game version itself by pinging.
 *
 * @param platform         the server software, such as {@code paper} or {@code neoforge}
 * @param minecraftVersion the game version the server runs, shown to operators
 * @param moonbaseVersion the backend artifact version, or empty for an older backend
 * @param content          each namespace of modded content a client must have, such as blocks, items, and entity
 *                         types outside {@code minecraft}, with the version of the mod that provides it, or an empty
 *                         string when no mod of that name is loaded
 */
public record BackendCompatibility(String platform, String minecraftVersion, Map<String, String> content,
                                   String moonbaseVersion) {
    public BackendCompatibility(String platform, String minecraftVersion, Map<String, String> content) {
        this(platform, minecraftVersion, content, version());
    }

    private static String version() {
        try (var stream = BackendCompatibility.class.getResourceAsStream("moonbase-version.txt")) {
            return stream == null ? "" : new String(stream.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException unavailable) {
            return "";
        }
    }

    public static final int MAX_BYTES = 64 * 1024;

    public BackendCompatibility {
        platform = Objects.requireNonNull(platform, "platform").strip().toLowerCase(Locale.ROOT);
        minecraftVersion = Objects.requireNonNull(minecraftVersion, "minecraftVersion").strip();
        content = Map.copyOf(new TreeMap<>(Objects.requireNonNull(content, "content")));
    }

    /**
     * Lists the content this server needs that a client coming from {@code origin} may be missing: namespaces
     * {@code origin} does not have, or has from another mod version. An empty result means the client can join.
     */
    public Map<String, String> missingFrom(BackendCompatibility origin) {
        Map<String, String> missing = new TreeMap<>();
        content.forEach((namespace, version) -> {
            if (!Objects.equals(origin.content().get(namespace), version)) {
                missing.put(namespace, version);
            }
        });
        return missing;
    }

    public byte[] encode() throws IOException {
        Properties values = new Properties();
        values.setProperty("platform", platform);
        if (!moonbaseVersion.isBlank()) {
            values.setProperty("moonbase-version", moonbaseVersion);
        }
        values.setProperty("minecraft-version", minecraftVersion);
        content.forEach((namespace, version) -> values.setProperty("content." + namespace, version));
        var bytes = new ByteArrayOutputStream();
        try (var writer = new OutputStreamWriter(bytes, StandardCharsets.UTF_8)) {
            values.store(writer, null);
        }
        if (bytes.size() > MAX_BYTES) {
            throw new IOException("The compatibility report is larger than " + MAX_BYTES + " bytes");
        }
        return bytes.toByteArray();
    }

    public static BackendCompatibility decode(byte[] bytes) throws IOException {
        if (bytes.length > MAX_BYTES) {
            throw new IOException("The compatibility report is too large");
        }
        Properties values = new Properties();
        values.load(new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8));
        String platform = values.getProperty("platform");
        String version = values.getProperty("minecraft-version");
        if (platform == null || version == null) {
            throw new IOException("The compatibility report needs platform and minecraft-version");
        }
        Map<String, String> content = new TreeMap<>();
        for (String key : values.stringPropertyNames()) {
            if (key.startsWith("content.")) {
                content.put(key.substring("content.".length()), values.getProperty(key));
            }
        }
        return new BackendCompatibility(platform, version, content, values.getProperty("moonbase-version", ""));
    }
}
