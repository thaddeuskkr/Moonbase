package dev.tkkr.moonbase.config;

import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Predicate;

import static dev.tkkr.moonbase.config.YamlDefaults.key;
import static dev.tkkr.moonbase.config.YamlDefaults.mapping;

/** Projects the shared templates onto a single server and feeds the same settings decoder as the backend link. */
public record StandaloneYaml(YamlDefaults settings, YamlDefaults messages, Properties values) {
    public static StandaloneYaml read(Path directory, Properties legacy) throws IOException {
        var yaml = YamlDefaults.yaml();
        var values = new Properties();
        var settings = read(yaml, directory.resolve("config.yml"), legacy, values);
        var messages = read(yaml, directory.resolve("messages.yml"), legacy, values);
        return new StandaloneYaml(settings, messages, values);
    }

    private static YamlDefaults read(Yaml yaml, Path path, Properties legacy, Properties values) throws IOException {
        String file = path.getFileName().toString();
        MappingNode defaults = template(yaml, file);
        boolean create = !Files.exists(path);
        String text = create ? null : Files.readString(path);
        if (create && legacy == null) {
            collect(defaults, defaults, "", values);
            return new YamlDefaults(path, YamlDefaults.serialize(yaml, defaults), true);
        }
        MappingNode current = create ? template(yaml, file) : mapping(yaml.compose(new StringReader(text)), file);
        if (create && legacy != null) {
            LegacyProperties.apply(yaml, current, legacy);
        }
        var result = YamlDefaults.merge(path, text, create, yaml, current, defaults, null);
        collect(current, defaults, "", values);
        return result;
    }

    private static MappingNode template(Yaml yaml, String file) throws IOException {
        var root = mapping(yaml.compose(new StringReader(YamlDefaults.bundled(file))), file);
        if (file.equals("messages.yml")) {
            retain(root, Set.of("response-prefix", "backend")::contains);
            retain(section(root, "backend"), name -> !name.startsWith("cross-server-")
                    && !name.equals("teleport-connect-failed") && !name.equals("teleport-kicked"));
        } else {
            retain(root, Set.of("utilities", "command-restrictions", "command-aliases", "announcements")::contains);
            var utilities = section(root, "utilities");
            retain(utilities, name -> !name.equals("server-vanilla-overrides"));
            retain(section(utilities, "teleport"), name -> !name.equals("cross-server"));
            // SnakeYAML attaches the end of Discord's commented example to the following utilities key.
            root.getValue().getFirst().getKeyNode().setBlockComments(null);
        }
        return root;
    }

    private static void retain(MappingNode root, Predicate<String> keep) throws IOException {
        var entries = root.getValue().iterator();
        while (entries.hasNext()) {
            if (!keep.test(key(entries.next()))) {
                entries.remove();
            }
        }
    }

    private static MappingNode section(MappingNode root, String name) throws IOException {
        return mapping(fields(root).get(name), name);
    }

    private static Map<String, Node> fields(MappingNode node) throws IOException {
        Map<String, Node> fields = new LinkedHashMap<>();
        for (NodeTuple tuple : node.getValue()) {
            if (fields.putIfAbsent(key(tuple), tuple.getValueNode()) != null) {
                throw new IOException("Duplicate YAML key " + key(tuple));
            }
        }
        return fields;
    }

    static String property(String path) {
        return switch (path) {
            case "response-prefix" -> "prefix";
            case "utilities.enabled" -> "utilities-enabled";
            default -> path.startsWith("utilities.") ? path.substring("utilities.".length()) : path;
        };
    }

    static String separator(String path) {
        return path.equals("utilities.motd") || path.equals("utilities.rules") ? "\n" : ",";
    }

    private static String scalar(Node node, String path) throws IOException {
        if (node instanceof ScalarNode scalar && !Tag.NULL.equals(node.getTag())) {
            return scalar.getValue();
        }
        throw new IOException(path + " must be a scalar value");
    }

    private static SequenceNode sequence(Node node, String path) throws IOException {
        if (node instanceof SequenceNode sequence) {
            return sequence;
        }
        throw new IOException(path + " must be a list");
    }

    // Walk the schema, not arbitrary user keys. A stray dotted key must never override a validated setting.
    private static void collect(MappingNode current, MappingNode schema, String parent, Properties values)
            throws IOException {
        var entries = fields(current);
        for (NodeTuple tuple : schema.getValue()) {
            String path = parent + key(tuple);
            Node node = entries.get(key(tuple));
            switch (path) {
                case "backend", "utilities.homes.limits" -> {
                    String prefix = path.equals("backend") ? "message." : "homes.limit.";
                    for (var entry : fields(mapping(node, path)).entrySet()) {
                        values.setProperty(prefix + entry.getKey(), scalar(entry.getValue(), path + "." + entry.getKey()));
                    }
                }
                case "command-aliases" -> {
                    for (var alias : fields(mapping(node, path)).entrySet()) {
                        if (alias.getKey().contains(".")) {
                            throw new IOException("Invalid command alias " + alias.getKey());
                        }
                        entry(values, "command-alias." + alias.getKey(), alias.getValue(), "run", Set.of("usage", "permission"));
                    }
                }
                case "announcements.messages" -> {
                    int index = 0;
                    for (Node item : sequence(node, path).getValue()) {
                        entry(values, "announcements.message." + ++index, item, "text", Set.of("prefix", "format"));
                    }
                }
                default -> {
                    if (tuple.getValueNode() instanceof MappingNode nested) {
                        collect(mapping(node, path), nested, path + ".", values);
                    } else if (tuple.getValueNode() instanceof SequenceNode) {
                        var items = new ArrayList<String>();
                        for (Node item : sequence(node, path).getValue()) {
                            items.add(scalar(item, path));
                        }
                        values.setProperty(property(path), String.join(separator(path), items));
                    } else {
                        values.setProperty(property(path), scalar(node, path));
                    }
                }
            }
        }
    }

    private static void entry(Properties values, String key, Node node, String required, Set<String> optional)
            throws IOException {
        if (node instanceof MappingNode mapping) {
            var fields = fields(mapping);
            values.setProperty(key, scalar(fields.remove(required), key + "." + required));
            for (var field : fields.entrySet()) {
                if (!optional.contains(field.getKey())) {
                    throw new IOException("Unknown " + key + " field " + field.getKey());
                }
                values.setProperty(key + "." + field.getKey(), scalar(field.getValue(), key + "." + field.getKey()));
            }
        } else {
            values.setProperty(key, scalar(node, key));
        }
    }
}
