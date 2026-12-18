package dev.tkkr.moonbase.config;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Properties;
import java.util.TreeMap;
import java.util.TreeSet;

/** One-time import into the bundled nodes keeps the current documentation, key order and YAML types. */
final class LegacyProperties {
    private LegacyProperties() {
    }

    static void apply(Yaml yaml, MappingNode root, Properties legacy) throws IOException {
        apply(yaml, root, legacy, "");
    }

    private static void apply(Yaml yaml, MappingNode mapping, Properties legacy, String parent) throws IOException {
        var tuples = mapping.getValue();
        for (int index = 0; index < tuples.size(); index++) {
            NodeTuple tuple = tuples.get(index);
            String path = parent + YamlDefaults.key(tuple);
            Node original = tuple.getValueNode();
            Object value = switch (path) {
                case "backend" -> {
                    var messages = (MappingNode) original;
                    for (String name : new TreeSet<>(legacy.stringPropertyNames())) {
                        if (name.startsWith("message.")) {
                            override(yaml, messages, name.substring("message.".length()), legacy.getProperty(name));
                        }
                    }
                    yield null;
                }
                case "utilities.homes.limits" -> {
                    var limits = new TreeMap<String, Integer>();
                    for (String name : legacy.stringPropertyNames()) {
                        if (name.startsWith("homes.limit.")) {
                            limits.put(name.substring("homes.limit.".length()), Integer.valueOf(legacy.getProperty(name).strip()));
                        }
                    }
                    yield limits;
                }
                case "command-aliases" -> {
                    var aliases = new TreeMap<String, Object>();
                    for (String name : names(legacy, "command-alias.")) {
                        aliases.put(name, entry(legacy, "command-alias." + name, "run", "usage", "permission"));
                    }
                    yield aliases;
                }
                case "announcements.messages" -> {
                    var entries = new TreeMap<Integer, Object>();
                    for (String number : names(legacy, "announcements.message.")) {
                        entries.put(Integer.valueOf(number), entry(legacy, "announcements.message." + number,
                                "text", "prefix", "format"));
                    }
                    yield List.copyOf(entries.values());
                }
                default -> {
                    if (original instanceof MappingNode nested) {
                        apply(yaml, nested, legacy, path + ".");
                        yield null;
                    }
                    yield convert(original, path, legacy.getProperty(StandaloneYaml.property(path)));
                }
            };
            if (value != null) {
                Node replacement = yaml.represent(value);
                if (replacement instanceof SequenceNode sequence && !sequence.getValue().isEmpty()) {
                    sequence.setFlowStyle(path.equals("announcements.messages") ? DumperOptions.FlowStyle.BLOCK
                            : ((SequenceNode) original).getFlowStyle());
                } else if (replacement instanceof MappingNode map && !map.getValue().isEmpty()) {
                    map.setFlowStyle(DumperOptions.FlowStyle.BLOCK);
                }
                YamlDefaults.replaceValue(tuples, index, replacement);
            }
        }
    }

    private static Object convert(Node template, String path, String value) throws IOException {
        if (value == null) {
            return null;
        }
        if (template instanceof SequenceNode) {
            if (value.isEmpty()) {
                return List.of();
            }
            if (StandaloneYaml.separator(path).equals("\n")) {
                return List.of(value.split("\n", -1));
            }
            return Arrays.stream(value.split(",")).map(String::strip).filter(item -> !item.isEmpty()).toList();
        }
        if (template.getTag().equals(Tag.INT)) {
            return Integer.valueOf(value.strip());
        }
        if (template.getTag().equals(Tag.BOOL)) {
            if (!value.strip().equalsIgnoreCase("true") && !value.strip().equalsIgnoreCase("false")) {
                throw new IOException(path + " must be true or false");
            }
            return Boolean.valueOf(value.strip());
        }
        return value;
    }

    private static void override(Yaml yaml, MappingNode messages, String name, String value) throws IOException {
        var entries = messages.getValue();
        for (int index = 0; index < entries.size(); index++) {
            if (YamlDefaults.key(entries.get(index)).equals(name)) {
                YamlDefaults.replaceValue(entries, index, yaml.represent(value));
                return;
            }
        }
        entries.add(new NodeTuple(yaml.represent(name), yaml.represent(value)));
    }

    private static List<String> names(Properties values, String prefix) {
        return values.stringPropertyNames().stream().filter(key -> key.startsWith(prefix))
                .map(key -> key.substring(prefix.length())).filter(key -> !key.contains(".")).toList();
    }

    private static Object entry(Properties values, String key, String required, String... optional) {
        var fields = new LinkedHashMap<String, String>();
        fields.put(required, values.getProperty(key));
        for (String field : optional) {
            if (values.containsKey(key + "." + field)) {
                fields.put(field, values.getProperty(key + "." + field));
            }
        }
        return fields.size() == 1 ? fields.get(required) : fields;
    }
}
