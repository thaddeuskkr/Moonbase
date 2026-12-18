package dev.tkkr.moonbase.velocity.config;

import dev.tkkr.moonbase.config.YamlDefaults;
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
        var files = YamlDefaults.readSettingsAndMessages(dataDirectory, AppConfig.Channel::defaultDiscordFormat);
        var settings = files.settings();
        var messages = files.messages();
        JsonNode root = mapper.readTree(settings.contents());
        AppConfig config = mapper.treeToValue(root, AppConfig.class);
        JsonNode messageRoot = mapper.readTree(messages.contents());
        if (messageRoot == null || !messageRoot.isObject()) {
            throw new IOException("messages.yml must contain a mapping of responses");
        }
        config.formats.responsePrefix = loadPrefix(messageRoot, config.formats.responsePrefix);
        restoreBlankFormats(config);
        config.messages = loadMessages(messageRoot);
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

    /** Notifications are turned off with their toggles, so a blank format falls back to the bundled one. */
    private static void restoreBlankFormats(AppConfig config) {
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

    private static String nonBlankOrDefault(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value;
    }

    /** Reads {@code response-prefix}, the first entry of {@code messages.yml}. */
    private static String loadPrefix(JsonNode root, String fallback) throws IOException {
        JsonNode prefix = root.get("response-prefix");
        if (prefix == null) {
            return fallback;
        }
        if (!prefix.isTextual()) {
            throw new IOException("messages.yml response-prefix must be text");
        }
        return prefix.textValue();
    }

    private static ResponseMessages loadMessages(JsonNode root) throws IOException {
        Map<String, String> flattened = new LinkedHashMap<>();
        for (var field : root.properties()) {
            if (field.getKey().equals("response-prefix")) {
                continue;
            }
            JsonNode value = field.getValue();
            if (value.isObject()) {
                flattenMessages(field.getKey(), value, flattened);
            } else if (value.isTextual()) {
                flattened.put(field.getKey(), value.textValue());
            } else {
                throw new IOException("messages.yml response " + field.getKey() + " must be text");
            }
        }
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
