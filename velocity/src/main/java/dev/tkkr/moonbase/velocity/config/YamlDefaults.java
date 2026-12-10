package dev.tkkr.moonbase.velocity.config;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.representer.Representer;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

record YamlDefaults(Path path, String contents, boolean changed) {

    static YamlDefaults read(Path directory, String file) throws IOException {
        Path path = directory.resolve(file);
        String defaults;
        try (var resource = YamlDefaults.class.getResourceAsStream("/" + file)) {
            if (resource == null) {
                throw new IOException("Missing bundled " + file);
            }
            defaults = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (Files.notExists(path)) {
            return new YamlDefaults(path, defaults, true);
        }

        String text = Files.readString(path);
        LoaderOptions loader = new LoaderOptions();
        loader.setProcessComments(true);
        DumperOptions dumper = new DumperOptions();
        dumper.setProcessComments(true);
        dumper.setIndent(2);
        dumper.setSplitLines(false);

        Yaml yaml = new Yaml(new SafeConstructor(loader), new Representer(dumper), dumper, loader);
        Node current = yaml.compose(new StringReader(text));
        Node bundled = yaml.compose(new StringReader(defaults));
        if (!(current instanceof MappingNode currentMapping) || !(bundled instanceof MappingNode defaultsMapping)) {
            throw new IOException(file + " must contain a mapping");
        }
        if (!addMissing(currentMapping, defaultsMapping)) {
            return new YamlDefaults(path, text, false);
        }
        StringWriter updated = new StringWriter();
        yaml.serialize(currentMapping, updated);
        return new YamlDefaults(path, updated.toString(), true);
    }

    private static boolean addMissing(MappingNode current, MappingNode defaults) throws IOException {
        Map<String, Node> values = new LinkedHashMap<>();
        for (NodeTuple tuple : current.getValue()) {
            String key = key(tuple);
            if (values.putIfAbsent(key, tuple.getValueNode()) != null) {
                throw new IOException("Duplicate YAML key " + key);
            }
        }
        boolean changed = false;
        for (NodeTuple tuple : defaults.getValue()) {
            Node existing = values.get(key(tuple));
            if (existing == null) {
                current.getValue().add(tuple);
                changed = true;
            } else if (existing instanceof MappingNode nested && tuple.getValueNode() instanceof MappingNode additions) {
                changed |= addMissing(nested, additions);
            }
        }
        return changed;
    }

    private static String key(NodeTuple tuple) throws IOException {
        if (tuple.getKeyNode() instanceof ScalarNode scalar) {
            return scalar.getValue();
        }
        throw new IOException("Configuration requires scalar YAML keys");
    }

    void saveIfChanged() throws IOException {
        if (!changed) {
            return;
        }
        Path temp = Files.createTempFile(path.getParent(), "." + path.getFileName(), ".tmp");
        try {
            Files.writeString(temp, contents);
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
