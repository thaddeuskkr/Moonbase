package dev.tkkr.moonbase.velocity.config;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.comments.CommentLine;
import org.yaml.snakeyaml.comments.CommentType;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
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
    /**
     * Earlier bundled values, by file and dotted key. A value still equal to its earlier default was never
     * customised, so it is replaced with the current default. A list of plain values is written as
     * {@code [a, b, c]}.
     */
    private static final Map<String, Map<String, String>> SUPERSEDED = Map.of("config.yml", Map.of(
            "formats.social-spy", "<color:#767676><bold>SS</bold> [<target> @ <server>]</color> "
                    + "<prefix><name><suffix><color:#767676><bold>»</bold></color> <message>",
            "utilities.vanilla-overrides", "[gamemode, give, time, weather, clear, xp, enchant, tp, list]"),
            "messages.yml", Map.ofEntries(
            Map.entry("root.status-help",
                    "<gray>Use <green>/moonbase help</green> to view available commands.</gray>"),
            Map.entry("dm-toggle.disabled",
                    "<green>Direct messages are now disabled. Use /dmtoggle to turn them back on.</green>"),
            Map.entry("group.status-none",
                    "<gray>You are not in a group. Use /group list to browse public groups.</gray>"),
            Map.entry("backend.seen-offline",
                    "<gray>Player <player> has been offline since <date> (UTC), last seen on <server>.</gray>"),
            Map.entry("backend.whois-offline",
                    "<gray><player> was last seen on <server> at <date> (UTC) · Total playtime <duration>.</gray>"),
            Map.entry("backend.standalone-invite",
                    "<yellow><sender> invited you to <group>. Use /group accept <group>.</yellow>"),
            Map.entry("backend.dmtoggle-disabled",
                    "<yellow>Direct messages are now disabled. Use /dmtoggle to turn them back on.</yellow>"),
            Map.entry("backend.playtime-top-next",
                    "<gray>Use <command> for the next page.</gray>"),
            Map.entry("backend.mail-next",
                    "<gray>Use <command> for the next page.</gray>"),
            Map.entry("backend.mail-received",
                    "<yellow>You have new mail from <player>. Use /mail read to read it.</yellow>"),
            Map.entry("backend.mail-unread",
                    "<yellow>You have <count> unread mail message(s). Use /mail read to read them.</yellow>"),
            Map.entry("backend.request-cancel-hint",
                    "<gray>To cancel this request, type /tpacancel.</gray>"),
            Map.entry("backend.request-accept-hint",
                    "<gray>To teleport, type /tpaccept.</gray>"),
            Map.entry("backend.request-deny-hint",
                    "<gray>To deny this request, type /tpdeny.</gray>"),
            Map.entry("backend.home-none",
                    "<red>You have not set a home. Use /sethome to set one.</red>"),
            Map.entry("me.usage",
                    "<red>Usage: /me <action> (maximum <max_length> characters)</red>"),
            Map.entry("root.help-entry",
                    "<green><usage></green>"),
            Map.entry("root.help-usage",
                    "<red>Usage: /moonbase help [command]</red>"),
            Map.entry("root.help-detail-usage",
                    "<gray>Usage: <green><usage></green></gray>"),
            Map.entry("channel.usage",
                    "<red>Usage: /channel <channel> [player]</red>"),
            Map.entry("direct.usage",
                    "<red>Usage: /msg <player> <message></red>"),
            Map.entry("reply.usage",
                    "<red>Usage: /reply <message></red>"),
            Map.entry("ignore.usage",
                    "<red>Usage: /ignore <player></red>"),
            Map.entry("group.create-usage",
                    "<red>Usage: /group create <name> [password]</red>"),
            Map.entry("group.list-empty",
                    "<gray>There are no public groups to join right now. Start one with /group create.</gray>"),
            Map.entry("group.join-usage",
                    "<red>Usage: /group join <name> [password]</red>"),
            Map.entry("group.invite-usage",
                    "<red>Usage: /group invite <player></red>"),
            Map.entry("group.accept-usage",
                    "<red>Usage: /group accept <name></red>"),
            Map.entry("group.chat-usage",
                    "<red>Usage: /group chat <message></red>"),
            Map.entry("group.not-member",
                    "<red>You are not in a group. Join one with /group join or start one with /group create.</red>"),
            Map.entry("group.root-usage",
                    "<red>Usage: /group <create|list|join|invite|accept|leave|chat></red>"),
            Map.entry("group.failure.not-member",
                    "<red>You are not in a group. Join one with /group join or start one with /group create.</red>"),
            Map.entry("broadcast.usage",
                    "<red>Usage: /broadcast <message> (maximum <max_length> characters)</red>"),
            Map.entry("clear-chat.usage",
                    "<red>Usage: /clearchat <channel></red>"),
            Map.entry("clear-chat.unknown",
                    "<red>That channel does not exist. Use /clearchat followed by a channel name.</red>"),
            Map.entry("social-spy.usage",
                    "<red>Usage: /socialspy [on|off]</red>"),
            Map.entry("backend.standalone-usage",
                    "<gray>Usage: <command></gray>"),
            Map.entry("backend.activity-usage",
                    "<red>Usage: /seen <player> or /playtime [player] [server]</red>"),
            Map.entry("backend.playtime-top-usage",
                    "<red>Usage: /playtimetop [server] [page]</red>"),
            Map.entry("backend.mail-usage",
                    "<red>Usage: /mail [read [page]], /mail send <player> <message>, or /mail clear "
                    + "[all|read|number]</red>"),
            Map.entry("backend.mail-clear-hint",
                    "<gray>Use /mail clear to delete all of your mail, /mail clear read for the messages you have "
                    + "read, or /mail clear <number> for one.</gray>"),
            Map.entry("backend.coordinate-usage",
                    "<red>Usage: /tppos [x y z] [yaw pitch] [world]</red>"),
            Map.entry("backend.spawn-usage",
                    "<red>Usage: /spawn [player]</red>"),
            Map.entry("backend.home-limit",
                    "<red>You can only set <limit> home(s). Remove one with /delhome or replace an existing "
                    + "one.</red>"),
            Map.entry("backend.renamehome-usage",
                    "<red>Usage: /renamehome [old name] [new name]</red>"),
            Map.entry("backend.speed-usage",
                    "<red>Usage: /speed [walk|fly] [0–10] [player]</red>"),
            Map.entry("backend.flight-speed-usage",
                    "<red>Usage: /flyspeed <0–10> [player]</red>"),
            Map.entry("backend.exp-usage",
                    "<red>Usage: /exp [show|reset|set|give] [player] [levels]</red>"),
            Map.entry("backend.give-usage",
                    "<red>Usage: /give [player|*] [item] [amount]</red>"),
            Map.entry("backend.itemlore-failed",
                    "<red>Hold an item and use /itemlore add, /itemlore set with a line number, or /itemlore clear. "
                    + "Items can have up to 32 lore lines.</red>"),
            Map.entry("backend.unlimited-usage",
                    "<red>Hold a placeable block or use /unlimited <item|list|clear>.</red>"),
            Map.entry("backend.time-failed",
                    "<red>Use /time set with day, noon, night, midnight, or a tick count. Worlds without a "
                    + "day-night cycle cannot change time.</red>"),
            Map.entry("backend.weather-failed",
                    "<red>Use /weather with clear, rain, or thunder, optionally followed by a duration from 1 to "
                    + "1000000 seconds.</red>"),
            Map.entry("backend.sudo-usage",
                    "<red>Usage: /sudo <player> <command></red>"),
            Map.entry("reload.usage",
                    "<red>Usage: /moonbase reload</red>")));

    /** {@code config.yml} and {@code messages.yml}, read together because a migration moves a key between them. */
    record SettingsAndMessages(YamlDefaults settings, YamlDefaults messages) {
    }

    /**
     * Reads {@code config.yml} and {@code messages.yml}. Versions up to 0.11 kept the response prefix in
     * {@code config.yml} as {@code formats.response-prefix}. When {@code messages.yml} has no {@code response-prefix}
     * yet, that value moves to the top of it, under the bundled comment. Nothing is written until
     * {@link #saveIfChanged()}.
     */
    static SettingsAndMessages readSettingsAndMessages(Path directory) throws IOException {
        Path settingsPath = directory.resolve("config.yml");
        Path messagesPath = directory.resolve("messages.yml");
        String settings = Files.exists(settingsPath) ? Files.readString(settingsPath) : null;
        String messages = Files.exists(messagesPath) ? Files.readString(messagesPath) : null;
        boolean moved = false;
        if (settings != null) {
            Yaml yaml = yaml();
            MappingNode settingsRoot = mapping(yaml.compose(new StringReader(settings)), "config.yml");
            MappingNode messagesRoot = mapping(yaml.compose(new StringReader(
                    messages != null ? messages : bundled("messages.yml"))), "messages.yml");
            int formats = indexOf(settingsRoot, "formats");
            if (formats >= 0 && settingsRoot.getValue().get(formats).getValueNode() instanceof MappingNode legacy
                    && indexOf(legacy, "response-prefix") >= 0
                    && legacy.getValue().get(indexOf(legacy, "response-prefix")).getValueNode() instanceof ScalarNode
                    && (messages == null || indexOf(messagesRoot, "response-prefix") < 0)) {
                int index = indexOf(legacy, "response-prefix");
                Node value = legacy.getValue().get(index).getValueNode();
                int existing = indexOf(messagesRoot, "response-prefix");
                if (existing >= 0) {
                    // No messages.yml yet: the bundled file already has the key, so only its value changes.
                    NodeTuple bundled = messagesRoot.getValue().get(existing);
                    messagesRoot.getValue().set(existing, new NodeTuple(bundled.getKeyNode(), value));
                } else {
                    MappingNode bundledMessages = mapping(
                            yaml.compose(new StringReader(bundled("messages.yml"))), "messages.yml");
                    Node key = bundledMessages.getValue().get(indexOf(bundledMessages, "response-prefix"))
                            .getKeyNode();
                    key.setBlockComments(ownComments(key.getBlockComments()));
                    if (!messagesRoot.getValue().isEmpty()) {
                        separate(messagesRoot.getValue().getFirst().getKeyNode());
                    }
                    messagesRoot.getValue().addFirst(new NodeTuple(key, value));
                }
                legacy.getValue().remove(index);
                settings = serialize(yaml, settingsRoot);
                messages = serialize(yaml, messagesRoot);
                moved = true;
            }
        }
        return new SettingsAndMessages(read(settingsPath, "config.yml", settings, moved),
                read(messagesPath, "messages.yml", messages, moved));
    }

    /** Returns the comment lines after the last blank line, which belong to the key rather than the file header. */
    private static java.util.List<CommentLine> ownComments(java.util.List<CommentLine> comments) {
        if (comments == null) {
            return null;
        }
        int start = 0;
        for (int index = 0; index < comments.size(); index++) {
            if (comments.get(index).getCommentType() == CommentType.BLANK_LINE) {
                start = index + 1;
            }
        }
        return new java.util.ArrayList<>(comments.subList(start, comments.size()));
    }

    /** Adds missing keys to {@code text}, or uses the bundled file when it is null. */
    private static YamlDefaults read(Path path, String file, String text, boolean changed) throws IOException {
        String defaults = bundled(file);
        if (text == null) {
            return new YamlDefaults(path, defaults, true);
        }
        Yaml yaml = yaml();
        MappingNode currentMapping = mapping(yaml.compose(new StringReader(text)), file);
        MappingNode defaultsMapping = mapping(yaml.compose(new StringReader(defaults)), file);
        boolean upgraded = upgrade(currentMapping, defaultsMapping, "", SUPERSEDED.getOrDefault(file, Map.of()));
        if (file.equals("config.yml")) {
            upgraded |= addDiscordFormats(yaml, currentMapping);
            int discord = indexOf(currentMapping, "discord");
            if (discord >= 0 && currentMapping.getValue().get(discord).getValueNode() instanceof MappingNode settings) {
                int guild = indexOf(settings, "guild-id");
                if (guild >= 0) {
                    settings.getValue().remove(guild);
                    upgraded = true;
                }
            }
        }
        if (!addMissing(currentMapping, defaultsMapping) && !upgraded) {
            return new YamlDefaults(path, text, changed);
        }
        return new YamlDefaults(path, serialize(yaml, currentMapping), true);
    }

    /** Fill missing templates without restoring or reordering operator-defined channels. */
    private static boolean addDiscordFormats(Yaml yaml, MappingNode root) throws IOException {
        int index = indexOf(root, "channels");
        if (index < 0 || !(root.getValue().get(index).getValueNode() instanceof SequenceNode channels)) {
            return false;
        }
        boolean changed = false;
        for (Node node : channels.getValue()) {
            MappingNode channel = mapping(node, "Channel");
            int id = indexOf(channel, "id");
            int format = indexOf(channel, "format");
            if (id < 0 || format < 0
                    || !(channel.getValue().get(id).getValueNode() instanceof ScalarNode name)) {
                continue;
            }
            if (indexOf(channel, "discord-format") >= 0 && indexOf(channel, "discord-username-format") >= 0
                    && indexOf(channel, "discord-message-format") >= 0) {
                continue;
            }
            int scope = indexOf(channel, "scope");
            boolean global = scope >= 0 && channel.getValue().get(scope).getValueNode() instanceof ScalarNode value
                    && "GLOBAL".equalsIgnoreCase(value.getValue());
            String fields = "discord-format: '" + AppConfig.Channel.defaultDiscordFormat(name.getValue()) + "'\n"
                    + "discord-username-format: '" + (global ? "[G] " : "") + "<name>'\n"
                    + "discord-message-format: '<message>'";
            var additions = mapping(yaml.compose(new StringReader(fields)), "Discord formats");
            for (NodeTuple addition : additions.getValue()) {
                int existing = indexOf(channel, key(addition));
                if (existing >= 0) {
                    format = existing;
                } else {
                    channel.getValue().add(++format, addition);
                    changed = true;
                }
            }
        }
        return changed;
    }

    /** Starts the comments above {@code key} with a blank line, unless they already do. */
    private static void separate(Node key) {
        java.util.List<CommentLine> comments = key.getBlockComments() == null
                ? new java.util.ArrayList<>() : new java.util.ArrayList<>(key.getBlockComments());
        if (comments.isEmpty() || comments.getFirst().getCommentType() != CommentType.BLANK_LINE) {
            comments.addFirst(new CommentLine(null, null, "", CommentType.BLANK_LINE));
        }
        key.setBlockComments(comments);
    }

    private static String bundled(String file) throws IOException {
        try (var resource = YamlDefaults.class.getResourceAsStream("/" + file)) {
            if (resource == null) {
                throw new IOException("Missing bundled " + file);
            }
            return new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Yaml yaml() {
        LoaderOptions loader = new LoaderOptions();
        loader.setProcessComments(true);
        DumperOptions dumper = new DumperOptions();
        dumper.setProcessComments(true);
        dumper.setIndent(2);
        dumper.setSplitLines(false);
        return new Yaml(new SafeConstructor(loader), new Representer(dumper), dumper, loader);
    }

    private static MappingNode mapping(Node node, String file) throws IOException {
        if (node instanceof MappingNode mapping) {
            return mapping;
        }
        throw new IOException(file + " must contain a mapping");
    }

    private static String serialize(Yaml yaml, MappingNode root) {
        StringWriter updated = new StringWriter();
        yaml.serialize(root, updated);
        return updated.toString();
    }

    private static int indexOf(MappingNode mapping, String key) throws IOException {
        var tuples = mapping.getValue();
        for (int index = 0; index < tuples.size(); index++) {
            if (key(tuples.get(index)).equals(key)) {
                return index;
            }
        }
        return -1;
    }


    private static boolean upgrade(MappingNode current, MappingNode defaults, String prefix,
                                   Map<String, String> superseded) throws IOException {
        if (superseded.isEmpty()) {
            return false;
        }
        Map<String, Node> bundled = new LinkedHashMap<>();
        for (NodeTuple tuple : defaults.getValue()) {
            bundled.put(key(tuple), tuple.getValueNode());
        }
        boolean changed = false;
        var tuples = current.getValue();
        for (int index = 0; index < tuples.size(); index++) {
            NodeTuple tuple = tuples.get(index);
            String path = prefix + key(tuple);
            Node replacement = bundled.get(key(tuple));
            if (tuple.getValueNode() instanceof MappingNode nested && replacement instanceof MappingNode additions) {
                changed |= upgrade(nested, additions, path + ".", superseded);
            } else if (tuple.getValueNode() instanceof ScalarNode scalar && replacement instanceof ScalarNode
                    && scalar.getValue().equals(superseded.get(path))) {
                tuples.set(index, new NodeTuple(tuple.getKeyNode(), replacement));
                changed = true;
            } else if (tuple.getValueNode() instanceof SequenceNode sequence && replacement instanceof SequenceNode
                    && superseded.containsKey(path) && superseded.get(path).equals(plainList(sequence))) {
                tuples.set(index, new NodeTuple(tuple.getKeyNode(), replacement));
                changed = true;
            }
        }
        return changed;
    }

    /** Writes a list of plain values as {@code [a, b, c]}, or returns null when it holds anything else. */
    private static String plainList(SequenceNode sequence) {
        var values = new java.util.ArrayList<String>();
        for (Node item : sequence.getValue()) {
            if (!(item instanceof ScalarNode scalar)) {
                return null;
            }
            values.add(scalar.getValue());
        }
        return "[" + String.join(", ", values) + "]";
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
