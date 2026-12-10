package dev.tkkr.moonbase.velocity.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class ConfigLoader {
    private final ObjectMapper mapper = new ObjectMapper(new YAMLFactory())
            .setPropertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    public AppConfig load(Path dataDirectory) throws IOException {
        Files.createDirectories(dataDirectory);
        var settings = YamlDefaults.read(dataDirectory, "config.yml");
        var messages = YamlDefaults.read(dataDirectory, "messages.yml");
        JsonNode root = mapper.readTree(settings.contents());
        AppConfig config = mapper.treeToValue(root, AppConfig.class);
        Path originalSettings = dataDirectory.resolve("config.yml");
        JsonNode previous = settings.changed() && Files.isRegularFile(originalSettings)
                ? mapper.readTree(originalSettings.toFile()) : root;
        migrateLifecycleNotifications(previous, config);
        config.messages = loadMessages(mapper.readTree(messages.contents()));
        String mariaUrl = System.getenv("MOONBASE_MARIADB_URL");
        if (mariaUrl != null && !mariaUrl.isBlank()) {
            config.mariadb.jdbcUrl = mariaUrl;
        }
        String mariaUsername = System.getenv("MOONBASE_MARIADB_USERNAME");
        if (mariaUsername != null && !mariaUsername.isBlank()) {
            config.mariadb.username = mariaUsername;
        }
        String mariaPassword = System.getenv("MOONBASE_MARIADB_PASSWORD");
        if (mariaPassword != null) {
            config.mariadb.password = mariaPassword;
        }
        String rabbitUri = System.getenv("MOONBASE_RABBITMQ_URI");
        if (rabbitUri != null && !rabbitUri.isBlank()) {
            config.rabbitmq.uri = rabbitUri;
        }
        config.validate();
        settings.saveIfChanged();
        messages.saveIfChanged();
        return config;
    }

    private static void migrateLifecycleNotifications(JsonNode root, AppConfig config) {
        if (!root.has("notifications") && config.notifications != null) {
            JsonNode formats = root.path("formats");
            config.notifications.localJoin = legacyNotificationEnabled(
                    formats, "join", config.formats.join, true);
            config.notifications.localLeave = legacyNotificationEnabled(
                    formats, "leave", config.formats.leave, true);
            config.notifications.globalJoin = legacyNotificationEnabled(
                    formats, "global-join", config.formats.globalJoin, false);
            config.notifications.globalLeave = legacyNotificationEnabled(
                    formats, "global-leave", config.formats.globalLeave, false);
        }

        AppConfig.Formats defaults = new AppConfig.Formats();
        config.formats.join = nonBlankOrDefault(config.formats.join, defaults.join);
        config.formats.leave = nonBlankOrDefault(config.formats.leave, defaults.leave);
        config.formats.globalJoin = nonBlankOrDefault(
                config.formats.globalJoin, defaults.globalJoin);
        config.formats.globalLeave = nonBlankOrDefault(
                config.formats.globalLeave, defaults.globalLeave);
        config.formats.serverSwitch = nonBlankOrDefault(
                config.formats.serverSwitch, defaults.serverSwitch);
    }

    private static boolean legacyNotificationEnabled(
            JsonNode formats,
            String key,
            String value,
            boolean defaultEnabled
    ) {
        if (!formats.isObject() || !formats.has(key)) {
            return defaultEnabled;
        }
        return value != null && !value.isBlank();
    }

    private static String nonBlankOrDefault(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value;
    }

    private static ResponseMessages loadMessages(JsonNode root) throws IOException {
        if (root == null || !root.isObject()) {
            throw new IOException("messages.yml must contain a mapping of responses");
        }
        Map<String, String> flattened = new LinkedHashMap<>();
        flattenMessages("", root, flattened);
        return new ResponseMessages(flattened);
    }

    private static void flattenMessages(
            String parent,
            JsonNode node,
            Map<String, String> flattened
    ) throws IOException {
        for (var field : node.properties()) {
            String path = parent.isEmpty() ? field.getKey() : parent + "." + field.getKey();
            JsonNode value = field.getValue();
            if (value.isObject()) {
                flattenMessages(path, value, flattened);
            } else if (value.isTextual()) {
                flattened.put(path, value.textValue());
            } else {
                throw new IOException("messages.yml response " + path + " must be text");
            }
        }
    }
}
