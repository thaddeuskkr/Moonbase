package dev.tkkr.moonbase.fabric.forwarding;

import com.moandjiezana.toml.Toml;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

/** Reads the FabricProxy-Lite operator settings alongside the Moonbase forwarding secret. */
record ForwardingSettings(byte[] secret, boolean onlineMode, boolean earlySend, boolean messageChain,
                          String disconnectMessage) {
    static ForwardingSettings load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("FabricProxy-Lite.toml");
        Toml config = Files.isRegularFile(path) ? new Toml().read(path.toFile()) : new Toml();
        Map<String, String> env = System.getenv();
        String secret = env.get("VELOCITY_FORWARDING_SECRET");
        if (secret == null) {
            secret = env.get("FABRIC_PROXY_SECRET");
        }
        if (secret == null && env.containsKey("FABRIC_PROXY_SECRET_FILE")) {
            try {
                secret = Files.readString(Path.of(env.get("FABRIC_PROXY_SECRET_FILE"))).stripTrailing();
            } catch (IOException error) {
                throw new IllegalStateException("Unable to read the Velocity forwarding secret file", error);
            }
        }
        if (secret == null) {
            secret = config.getString("secret", "");
        }
        if (secret.isBlank() && !env.getOrDefault("MOONBASE_PROXY_URL", "").isBlank()) {
            throw new IllegalStateException("Set VELOCITY_FORWARDING_SECRET to the proxy's modern forwarding secret");
        }
        return new ForwardingSettings(secret.getBytes(StandardCharsets.UTF_8),
                setting(env, config, "FABRIC_PROXY_HACK_ONLINE_MODE", "hackOnlineMode", true),
                setting(env, config, "FABRIC_PROXY_HACK_EARLY_SEND", "hackEarlySend", false),
                setting(env, config, "FABRIC_PROXY_HACK_MESSAGE_CHAIN", "hackMessageChain", false),
                env.getOrDefault("FABRIC_PROXY_DISCONNECT_MESSAGE",
                        config.getString("disconnectMessage", "This server requires you to connect with Velocity.")));
    }

    boolean enabled() {
        return secret.length != 0;
    }

    private static boolean setting(Map<String, String> env, Toml config, String name, String key, boolean fallback) {
        String override = env.get(name);
        return override == null ? Objects.requireNonNullElse(config.getBoolean(key), fallback)
                : Boolean.parseBoolean(override);
    }
}
