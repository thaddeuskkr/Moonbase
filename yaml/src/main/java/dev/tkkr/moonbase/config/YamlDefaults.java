package dev.tkkr.moonbase.config;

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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

public record YamlDefaults(Path path, String contents, boolean changed) {
    /**
     * Earlier bundled values, by file and dotted key. A value still equal to its earlier default was never
     * customised, so it is replaced with the current default. A list of plain values is written as
     * {@code [a, b, c]}.
     */
    private static final Map<String, String> PREVIOUS_CLICKABLE_DEFAULTS = Map.of(
            "discord.usage", "<gray>Use /discord to check your link, /discord link to get a code or /discord unlink to disconnect.</gray>",
            "discord.linked", "<gray>Linked to Discord ID <white><account></white>. <click:suggest_command:\"/discord unlink\"><yellow>[Unlink]</yellow></click></gray>",
            "discord.code",
                    "<gray><click:copy_to_clipboard:\"<code>\"><hover:show_text:\"Copy your one-time code\"><green>[Copy code]</green></hover></click> then use <white>/link</white> in Discord within 5 minutes. Stay online and keep the code private.</gray>",
            "backend.mail-entry", "<gray><number>. <sender> · <age> ago:</gray> <message> <click:suggest_command:\"/mail send <sender> \"><hover:show_text:\"Write back\"><green>[Reply]</green></hover></click> <click:suggest_command:\"/mail clear <number>\"><hover:show_text:\"Review before deleting\"><yellow>[Delete]</yellow></hover></click>",
            "backend.mail-entry-unread", "<gray><number>.</gray> <yellow>New</yellow> <white><sender></white> <gray>· <age> ago:</gray> <message> <click:suggest_command:\"/mail send <sender> \"><hover:show_text:\"Write back\"><green>[Reply]</green></hover></click> <click:suggest_command:\"/mail clear <number>\"><hover:show_text:\"Review before deleting\"><yellow>[Delete]</yellow></hover></click>",
            "backend.standalone-invite", "<yellow><sender> invited you to <group>. Use <click:run_command:\"/group accept <group>\"><hover:show_text:\"Click to run /group accept <group>\"><green>/group accept <group></green></hover></click>.</yellow>",
            "group.root-usage", "<red>Usage: <click:suggest_command:\"/group \"><hover:show_text:\"Click to fill in /group\">/group <create|list|join|invite|accept|leave|chat></hover></click></red>");

    private static final Map<String, Map<String, String>> SUPERSEDED = Map.of("config.yml", Map.of(
            "formats.social-spy", "<color:#767676><bold>SS</bold> [<target> @ <server>]</color> "
                    + "<prefix><name><suffix><color:#767676><bold>»</bold></color> <message>",
            "utilities.settings-menu.title", "Moonbase Settings",
            "utilities.max-item-amount", "64",
            "utilities.settings-menu.buttons", "[homes=Homes, stats=Player stats, leaders=Leaderboards, teleport=Teleport settings, friends=Friends, groups=Groups, chat=Chat settings, gameplay=Gameplay settings]",
            "utilities.vanilla-overrides", "[gamemode, give, time, weather, clear, xp, enchant, tp, list]"),
            "messages.yml", Map.ofEntries(
            Map.entry("backend.alert-usage", "<yellow>Use /alert show|countdown (seconds) (colour) (outputs) (message) or /alert stop.</yellow>"),
            Map.entry("backend.afk-on", "<yellow>You are AFK.</yellow> <gray>Move, chat or use /afk off to return.</gray>"),
            Map.entry("backend.travel-confirm", "<yellow><question></yellow> <click:run_command:\"<command>\"><green>[Confirm]</green></click>"),
            Map.entry("backend.friend-request", "<yellow><player> sent a friend request. Open Friends → Friend requests.</yellow>"),
            Map.entry("backend.settings-trusted-full", "<red>Remove a visitor before adding another.</red>"),
            Map.entry("backend.settings-trusted-help", "<gray>Trusted visitors can /tpa to you. They cannot summon you.</gray> <click:suggest_command:\"/moonbase settings trusted add \"><hover:show_text:\"Enter a full player name\"><green>[Add]</green></hover></click>"),
            Map.entry("backend.settings-trusted-remove", "<white><player></white> <click:run_command:\"/moonbase settings trusted remove <id>\"><hover:show_text:\"Stop automatic visits\"><yellow>[Remove]</yellow></hover></click>"),
            Map.entry("backend.settings-back", "<click:run_command:\"/moonbase settings\"><hover:show_text:\"Personal preferences\"><green>[Back to settings]</green></hover></click>"),
            Map.entry("discord.usage",
                    "<gray>Use /moonbase discord to link or /moonbase discord unlink to disconnect.</gray>"),
            Map.entry("discord.code",
                    "<gray><click:copy_to_clipboard:\"<code>\"><hover:show_text:\"Copy your one-time code\"><green>[Copy code]</green></hover></click> then paste it into the Discord bot’s <white>/link</white> command within 5 minutes. Stay online and keep the code private.</gray>"),
            Map.entry("discord.linked",
                    "<gray>Linked to Discord ID <white><account></white>. <click:suggest_command:\"/moonbase discord unlink\"><yellow>[Unlink]</yellow></click></gray>"),
            Map.entry("root.help-detail-heading",
                    "<color:#cba6f7><bold>/moonbase <command></bold></color>"),
            Map.entry("backend.tpauto-disabled", "<yellow>You are no longer automatically approving teleport requests.</yellow>"),
            Map.entry("backend.tpauto-disabled-other", "<yellow><player> is no longer automatically approving teleport requests.</yellow>"),
            Map.entry("backend.standalone-reload-failed",
                    "<red>Moonbase could not reload config.properties. Check the server console for details.</red>"),
            Map.entry("backend.home-list", "<gray>Homes: <destinations></gray>"),
            Map.entry("backend.warp-list", "<gray>Warps: <destinations></gray>"),
            Map.entry("backend.mail-entry", "<gray><number>. <sender> · <age> ago:</gray> <message>"),
            Map.entry("backend.mail-entry-unread", "<gray><number>.</gray> <yellow>New</yellow> <white><sender></white> <gray>· <age> ago:</gray> <message>"),
            Map.entry("backend.standalone-chat", "<gray>[<channel>] <sender> »</gray> <message>"),
            Map.entry("backend.playtime-boards", "<click:run_command:\"/playtimetop @today\"><green>[Today]</green></click> <click:run_command:\"/playtimetop @week\"><green>[Week]</green></click> <click:run_command:\"/playtimetop @month\"><green>[Month]</green></click> <click:run_command:/playtimetop><green>[All time]</green></click>"),
            Map.entry("backend.playtime-top-entry", "<gray><rank>.</gray> <white><player></white> <gray>· <duration></gray>"),
            Map.entry("backend.playtime-top-entry-self", "<gray><rank>.</gray> <green><player></green> <gray>· <duration></gray>"),
            Map.entry("backend.dashboard-member", "<white><player></white> <gray>· <role></gray>"),
            Map.entry("backend.dashboard-kick", "<white><player></white> <gray>· <role></gray> <click:suggest_command:\"/group kick <player>\"><hover:show_text:\"Click to fill in /group kick <player>\"><yellow>[Kick]</yellow></hover></click>"),
            Map.entry("backend.dashboard-promote", "<white><player></white> <gray>· <role></gray> <click:suggest_command:\"/group promote <player>\"><hover:show_text:\"Click to fill in /group promote <player>\"><yellow>[Promote]</yellow></hover></click> <click:suggest_command:\"/group kick <player>\"><hover:show_text:\"Click to fill in /group kick <player>\"><yellow>[Kick]</yellow></hover></click> <click:suggest_command:\"/group ban <player>\"><hover:show_text:\"Click to fill in /group ban <player>\"><yellow>[Ban]</yellow></hover></click>"),
            Map.entry("backend.dashboard-demote", "<white><player></white> <gray>· <role></gray> <click:suggest_command:\"/group demote <player>\"><hover:show_text:\"Click to fill in /group demote <player>\"><yellow>[Demote]</yellow></hover></click> <click:suggest_command:\"/group kick <player>\"><hover:show_text:\"Click to fill in /group kick <player>\"><yellow>[Kick]</yellow></hover></click> <click:suggest_command:\"/group ban <player>\"><hover:show_text:\"Click to fill in /group ban <player>\"><yellow>[Ban]</yellow></hover></click>"),
            Map.entry("backend.dashboard-revoke", "<white><player></white> <gray>· <role></gray> <click:suggest_command:\"/group revoke <player>\"><hover:show_text:\"Click to fill in /group revoke <player>\"><yellow>[Revoke]</yellow></hover></click>"),
            Map.entry("backend.menu-title", "<gold>━━ Moonbase ━━</gold> <gray>Welcome, <player></gray>"),
            Map.entry("backend.menu-section", "<gray><section></gray><buttons>"),
            Map.entry("root.status-help",
                    "<gray>Use <green>/moonbase help</green> to view available commands.</gray>"),
            Map.entry("dm-toggle.disabled",
                    "<green>Direct messages are now disabled. Use /dmtoggle to turn them back on.</green>"),
            Map.entry("group.status-none",
                    "<gray>You are not in a group. Use /group list to browse public groups.</gray>"),
            Map.entry("backend.seen-offline",
                    "<gray>Player <player> was last seen on <server> <relative> (<time> UTC).</gray>"),
            Map.entry("backend.whois-offline",
                    "<gray><player> was last seen on <server> <relative> (<time> UTC) · Total playtime <duration>.</gray>"),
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
            Map.entry("group.failure.already-member", "<red>You or the target player is already in a group.</red>"),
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
    public record SettingsAndMessages(YamlDefaults settings, YamlDefaults messages) {
    }

    /**
     * Reads {@code config.yml} and {@code messages.yml}. Versions up to 0.11 kept the response prefix in
     * {@code config.yml} as {@code formats.response-prefix}. When {@code messages.yml} has no {@code response-prefix}
     * yet, that value moves to the top of it, under the bundled comment. Nothing is written until
     * {@link #saveIfChanged()}.
     */
    public static SettingsAndMessages readSettingsAndMessages(Path directory, Function<String, String> discordFormat)
            throws IOException {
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
        return new SettingsAndMessages(read(settingsPath, "config.yml", settings, moved, discordFormat),
                read(messagesPath, "messages.yml", messages, moved, discordFormat));
    }

    /** Returns the comment lines after the last blank line, which belong to the key rather than the file header. */
    private static List<CommentLine> ownComments(List<CommentLine> comments) {
        if (comments == null) {
            return null;
        }
        int start = 0;
        for (int index = 0; index < comments.size(); index++) {
            if (comments.get(index).getCommentType() == CommentType.BLANK_LINE) {
                start = index + 1;
            }
        }
        return new ArrayList<>(comments.subList(start, comments.size()));
    }

    /** Adds missing keys to {@code text}, or uses the bundled file when it is null. */
    private static YamlDefaults read(Path path, String file, String text, boolean changed,
                                     Function<String, String> discordFormat) throws IOException {
        String defaults = bundled(file);
        if (text == null) {
            return new YamlDefaults(path, defaults, true);
        }
        Yaml yaml = yaml();
        MappingNode currentMapping = mapping(yaml.compose(new StringReader(text)), file);
        MappingNode defaultsMapping = mapping(yaml.compose(new StringReader(defaults)), file);
        return merge(path, text, changed, yaml, currentMapping, defaultsMapping, discordFormat);
    }

    static YamlDefaults merge(Path path, String text, boolean changed, Yaml yaml, MappingNode currentMapping,
                              MappingNode defaultsMapping, Function<String, String> discordFormat) throws IOException {
        String file = path.getFileName().toString();
        boolean upgraded = upgrade(currentMapping, defaultsMapping, "", SUPERSEDED.getOrDefault(file, Map.of()));
        if (file.equals("config.yml")) {
            for (String buttons : List.of(
                    "[homes=Homes, stats=Player stats, leaders=Leaderboards, teleport=Teleport settings, chat=Chat settings, gameplay=Gameplay settings]",
                    "[homes=Homes, stats=Player Stats, leaders=Leaderboards, teleport=Teleport Settings, friends=Friends, groups=Groups, chat=Chat Settings, gameplay=Gameplay Settings]")) {
                upgraded |= upgrade(currentMapping, defaultsMapping, "", Map.of("utilities.settings-menu.buttons", buttons));
            }
        }
        if (file.equals("messages.yml")) {
            upgraded |= upgrade(currentMapping, defaultsMapping, "", PREVIOUS_CLICKABLE_DEFAULTS);
            upgraded |= upgrade(currentMapping, defaultsMapping, "", Map.ofEntries(
                    Map.entry("backend.friend-request", "<yellow><player> sent a friend request. Use /moonbase settings friends received.</yellow>"),
                    Map.entry("backend.tpauto-disabled", "<yellow>Auto-accept for everyone is off. Your trusted visitors list still applies.</yellow>"),
                    Map.entry("backend.tpauto-disabled-other", "<yellow>Auto-accept for everyone is off for <player>. Their trusted visitors list still applies.</yellow>"),
                    Map.entry("backend.seen-offline",
                            "<gray>Player <player> has been offline since <date> (UTC), last seen on <server>.</gray>"),
                    Map.entry("backend.whois-offline",
                            "<gray><player> was last seen on <server> at <date> (UTC) · Total playtime <duration>.</gray>")));
            upgraded |= upgrade(currentMapping, defaultsMapping, "", Map.of("group.root-usage",
                    "<red>Usage: <click:suggest_command:\"/group \"><hover:show_text:\"Click to fill in /group\">/group <create|list|mine|members|settings|homes|home|sethome|delhome|tag|colour|switch|join|invite|invites|accept|decline|revoke|leave|chat|send|kick|ban|unban|bans|promote|demote|transfer|rename|privacy|password|listing|disband></hover></click></red>"));
            upgraded |= upgrade(currentMapping, defaultsMapping, "", Map.of("group.root-usage",
                    "<red>Usage: <click:suggest_command:\"/group \"><hover:show_text:\"Click to fill in /group\">/group <create|list|mine|members|settings|switch|join|invite|invites|accept|decline|revoke|leave|chat|send|kick|ban|unban|bans|promote|demote|transfer|rename|privacy|password|listing|disband></hover></click></red>"));
            upgraded |= upgrade(currentMapping, defaultsMapping, "", Map.of("group.root-usage",
                    "<red>Usage: <click:suggest_command:\"/group \"><hover:show_text:\"Click to fill in /group\">/group <create|list|mine|switch|join|invite|invites|accept|decline|revoke|leave|chat|send|kick|ban|unban|bans|promote|demote|transfer|rename|privacy|password|listing|disband></hover></click></red>"));
            upgraded |= upgrade(currentMapping, defaultsMapping, "", Map.of("group.root-usage",
                    "<red>Usage: <click:suggest_command:\"/group \"><hover:show_text:\"Click to fill in /group\">/group <create|list|mine|switch|join|invite|accept|leave|chat|send|kick|promote|demote|transfer|rename|disband></hover></click></red>"));
        }
        if (discordFormat != null && file.equals("config.yml")) {
            upgraded |= addDiscordFormats(yaml, currentMapping, discordFormat);
            int discord = indexOf(currentMapping, "discord");
            if (discord >= 0 && currentMapping.getValue().get(discord).getValueNode() instanceof MappingNode settings) {
                int guild = indexOf(settings, "guild-id");
                if (guild >= 0) {
                    settings.getValue().remove(guild);
                    upgraded = true;
                }
            }
        }
        boolean added = addMissing(currentMapping, defaultsMapping);
        if (!added && !upgraded && text != null) {
            return new YamlDefaults(path, text, changed);
        }
        return new YamlDefaults(path, serialize(yaml, currentMapping), true);
    }

    /** Fill missing templates without restoring or reordering operator-defined channels. */
    private static boolean addDiscordFormats(Yaml yaml, MappingNode root, Function<String, String> discordFormat)
            throws IOException {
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
            String fields = "discord-format: '" + discordFormat.apply(name.getValue()) + "'\n"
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
        List<CommentLine> comments = key.getBlockComments() == null
                ? new ArrayList<>() : new ArrayList<>(key.getBlockComments());
        if (comments.isEmpty() || comments.getFirst().getCommentType() != CommentType.BLANK_LINE) {
            comments.addFirst(new CommentLine(null, null, "", CommentType.BLANK_LINE));
        }
        key.setBlockComments(comments);
    }

    static String bundled(String file) throws IOException {
        try (var resource = YamlDefaults.class.getResourceAsStream(file)) {
            if (resource == null) {
                throw new IOException("Missing bundled " + file);
            }
            return new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static Yaml yaml() {
        LoaderOptions loader = new LoaderOptions();
        loader.setProcessComments(true);
        loader.setAllowDuplicateKeys(false);
        DumperOptions dumper = new DumperOptions();
        dumper.setProcessComments(true);
        dumper.setIndent(2);
        dumper.setSplitLines(false);
        return new Yaml(new SafeConstructor(loader), new Representer(dumper), dumper, loader);
    }

    static MappingNode mapping(Node node, String file) throws IOException {
        if (node instanceof MappingNode mapping) {
            return mapping;
        }
        throw new IOException(file + " must contain a mapping");
    }

    static String serialize(Yaml yaml, MappingNode root) {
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
                if (path.equals("utilities.max-item-amount") && !upgradeItemLimitHelp(tuple, defaults)) continue;
                replaceValue(tuples, index, replacement);
                changed = true;
            } else if (tuple.getValueNode() instanceof SequenceNode sequence && replacement instanceof SequenceNode
                    && superseded.containsKey(path) && superseded.get(path).equals(plainList(sequence))) {
                replaceValue(tuples, index, replacement);
                changed = true;
            }
        }
        return changed;
    }

    /** Refresh the bundled help once so an operator can subsequently choose a one-stack limit again. */
    private static boolean upgradeItemLimitHelp(NodeTuple tuple, MappingNode defaults) throws IOException {
        Node key = tuple.getKeyNode();
        var bundled = defaults.getValue().get(indexOf(defaults, "max-item-amount")).getKeyNode();
        var help = bundled.getBlockComments().getLast();
        var comments = new ArrayList<CommentLine>();
        if (key.getBlockComments() != null) comments.addAll(key.getBlockComments());
        if (comments.stream().anyMatch(line -> line.getValue().equals(help.getValue()))) return false;
        comments.removeIf(line -> line.getValue().strip().equals("Most items /item and /give hand out at once, up to 2304."));
        comments.add(help);
        key.setBlockComments(comments);
        return true;
    }

    /** Writes a list of plain values as {@code [a, b, c]}, or returns null when it holds anything else. */
    private static String plainList(SequenceNode sequence) {
        var values = new ArrayList<String>();
        for (Node item : sequence.getValue()) {
            if (!(item instanceof ScalarNode scalar)) {
                return null;
            }
            values.add(scalar.getValue());
        }
        return "[" + String.join(", ", values) + "]";
    }

    static void replaceValue(List<NodeTuple> tuples, int index, Node replacement) {
        NodeTuple tuple = tuples.get(index);
        Node old = tuple.getValueNode();
        replacement.setInLineComments(old.getInLineComments());
        replacement.setBlockComments(old.getBlockComments());
        replacement.setEndComments(old.getEndComments());
        tuples.set(index, new NodeTuple(tuple.getKeyNode(), replacement));
    }

    /** Insert each run after its preceding sibling, or before the first known sibling for a missing prefix.
     * Never sort the operator's entries or repopulate lists and free-form maps. */
    private static boolean addMissing(MappingNode current, MappingNode defaults) throws IOException {
        var tuples = current.getValue();
        Map<String, NodeTuple> existing = new LinkedHashMap<>();
        for (NodeTuple tuple : tuples) {
            if (existing.putIfAbsent(key(tuple), tuple) != null) {
                throw new IOException("Duplicate YAML key " + key(tuple));
            }
        }
        boolean changed = false;
        NodeTuple previous = null;
        var missing = new ArrayList<NodeTuple>();
        for (NodeTuple tuple : defaults.getValue()) {
            NodeTuple found = existing.get(key(tuple));
            if (found == null) {
                missing.add(tuple);
                continue;
            }
            if (!missing.isEmpty()) {
                int position = previous == null ? tuples.indexOf(found) : tuples.indexOf(previous) + 1;
                if (position < tuples.size() && tuples.get(position) == found) {
                    reclaimComments(missing, found.getKeyNode());
                }
                tuples.addAll(position, missing);
                missing.clear();
                changed = true;
            }
            previous = found;
            if (found.getValueNode() instanceof MappingNode nested
                    && tuple.getValueNode() instanceof MappingNode additions) {
                changed |= addMissing(nested, additions);
            }
        }
        if (!missing.isEmpty()) {
            tuples.addAll(previous == null ? tuples.size() : tuples.indexOf(previous) + 1, missing);
            changed = true;
        }
        if (changed && current.getFlowStyle() == DumperOptions.FlowStyle.FLOW) {
            expand(current);
        }
        return changed;
    }

    /** Deleting just the key leaves its comments attached to the next key. Only reclaim a verbatim prefix. */
    private static void reclaimComments(List<NodeTuple> missing, Node next) {
        var comments = next.getBlockComments();
        if (comments == null || comments.isEmpty()) {
            return;
        }
        int offset = 0;
        for (NodeTuple tuple : missing) {
            var bundled = tuple.getKeyNode().getBlockComments();
            if (bundled == null || bundled.isEmpty()) {
                continue;
            }
            int start = offset;
            for (var line : bundled) {
                if (offset == comments.size() || line.getCommentType() != comments.get(offset).getCommentType()
                        || !line.getValue().equals(comments.get(offset).getValue())) {
                    offset = start;
                    break;
                }
                offset++;
            }
            if (offset == start) {
                break;
            }
        }
        if (offset > 0) {
            next.setBlockComments(new ArrayList<>(comments.subList(offset, comments.size())));
        }
    }

    /** A block mapping cannot carry a trailing inline comment. Keep it above the first entry. */
    private static void expand(MappingNode current) {
        current.setFlowStyle(DumperOptions.FlowStyle.BLOCK);
        var trailing = current.getInLineComments();
        if (trailing == null || trailing.isEmpty()) {
            return;
        }
        Node first = current.getValue().getFirst().getKeyNode();
        var comments = new ArrayList<CommentLine>();
        for (var comment : trailing) {
            comments.add(new CommentLine(null, null, comment.getValue(), CommentType.BLOCK));
        }
        if (first.getBlockComments() != null) {
            comments.addAll(first.getBlockComments());
        }
        first.setBlockComments(comments);
        current.setInLineComments(null);
    }

    static String key(NodeTuple tuple) throws IOException {
        if (tuple.getKeyNode() instanceof ScalarNode scalar) {
            return scalar.getValue();
        }
        throw new IOException("Configuration requires scalar YAML keys");
    }

    public void saveIfChanged() throws IOException {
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
