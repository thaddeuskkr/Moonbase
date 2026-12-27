package dev.tkkr.moonbase.velocity.config;

import dev.tkkr.moonbase.velocity.Permissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigLoaderTest {
    @TempDir
    Path directory;

    @Test
    void limboServersDefaultToNoneAndMatchExactNamesIgnoringCase() throws Exception {
        var loader = new ConfigLoader();
        var file = directory.resolve("config.yml");
        Files.writeString(file, "backend-link:\n  enabled: true # keep\n");
        assertTrue(loader.load(directory).backendLink.limboServers.isEmpty());
        assertInOrder(Files.readString(file), "enabled: true # keep", "limbo-servers: []");
        Files.writeString(file, "backend-link:\n  limbo-servers: [' Queue ', LIMBO, limbo]\n");
        assertEquals(java.util.Set.of("queue", "limbo"), loader.load(directory).backendLink.limboServers);
        Files.writeString(file, "backend-link:\n  limbo-servers: [' ']\n");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> loader.load(directory))
                .getMessage().contains("limbo-servers"));
    }

    @Test
    void missingKeysFollowBundledNeighboursWithoutSortingExistingEntries() throws Exception {
        Path config = directory.resolve("config.yml");
        Path messages = directory.resolve("messages.yml");
        Files.writeString(config, """
                instance-id: custom # current
                utilities:
                  near-radius: 90
                  teleport:
                    request-timeout-seconds: 33
                    # my delay
                    delay-seconds: 9 # keep
                    custom: extra
                    safe-landing: false
                  custom: retained
                # my aliases
                command-aliases: {}
                """);
        Files.writeString(messages, """
                backend:
                  seen-offline: 'custom <player>' # preserve
                  whois-offline: 'my whois'
                """);
        var loader = new ConfigLoader();
        var loaded = loader.load(directory);
        assertEquals(9, loaded.utilities.settings().teleport().delaySeconds());
        String yaml = Files.readString(config);
        String replies = Files.readString(messages);
        assertInOrder(yaml, "instance-id: custom # current", "default-channel:", "backend-link:", "utilities:",
                "near-radius: 90", "teleport:", "request-timeout-seconds: 33", "request-cooldown-seconds: 5",
                "# my delay", "delay-seconds: 9 # keep", "cancel-on-move:", "custom: extra", "safe-landing: false",
                "safe-landing-radius:", "custom: retained", "command-restrictions:", "# my aliases", "command-aliases:");
        assertInOrder(replies, "response-prefix:", "general:", "backend:", "seen-offline: 'custom <player>' # preserve",
                "seen-online:", "whois-online:", "whois-offline: 'my whois'");
        loader.load(directory);
        assertEquals(yaml, Files.readString(config));
        assertEquals(replies, Files.readString(messages));
    }

    private static void assertInOrder(String yaml, String... keys) {
        int offset = 0;
        for (String key : keys) {
            int next = yaml.indexOf(key, offset);
            assertTrue(next >= 0, "Expected " + key + " after offset " + offset);
            offset = next + key.length();
        }
    }

    @Test
    void discordInviteAliasOnlyConflictsWhenLinkingIsEnabled() throws Exception {
        var file = directory.resolve("config.yml");
        var yaml = """
                command-aliases:
                  discord: rules
                discord:
                  bot-enabled: false
                  bot-token: test
                  routes:
                    server:
                      servers: [lobby]
                """;
        Files.writeString(file, yaml);
        var loader = new ConfigLoader();
        assertTrue(loader.load(directory).aliases().get("discord").isPresent());
        Files.writeString(file, yaml.replace("bot-enabled: false", "bot-enabled: true"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> loader.load(directory))
                .getMessage().contains("discord"));
    }

    @Test
    void discordLinkPromptsUpgradeOnlyTheBundledWording() throws Exception {
        var messages = directory.resolve("messages.yml");
        Files.writeString(messages, """
                discord:
                  usage: '<gray>Use /moonbase discord to link or /moonbase discord unlink to disconnect.</gray>'
                  linked: '<gray>Linked to Discord ID <white><account></white>. <click:suggest_command:"/moonbase discord unlink"><yellow>[Unlink]</yellow></click></gray>'
                  code: 'Custom <code>'
                """);
        var templates = new ConfigLoader().load(directory).messages.templates();
        assertTrue(templates.get("discord.usage").contains("/discord link"));
        assertTrue(templates.get("discord.linked").contains("/discord unlink"));
        assertEquals("Custom <code>", templates.get("discord.code"));
    }

    @Test
    void previousDiscordCodePromptsUpgradeToTheReadableCode() throws Exception {
        for (String action : java.util.List.of("then use <white>/link</white> in Discord",
                "then paste it into the Discord bot’s <white>/link</white> command")) {
            Files.writeString(directory.resolve("messages.yml"), """
                    discord:
                      code: '<gray><click:copy_to_clipboard:"<code>"><hover:show_text:"Copy your one-time code"><green>[Copy code]</green></hover></click> %s within 5 minutes. Stay online and keep the code private.</gray>'
                    """.formatted(action));
            assertTrue(new ConfigLoader().load(directory).messages.templates().get("discord.code").contains("Hover to read"));
        }
    }

    @Test
    void discordFormatsFollowChannelIdsAndOnlyMissingFieldsAreAdded() throws Exception {
        Path path = directory.resolve("config.yml");
        Files.writeString(path, """
                default-channel: builders
                channels:
                - id: builders
                  display-name: Builders
                  scope: GLOBAL
                  format: '<name> <message>' # keep this comment
                - id: global
                  display-name: Global
                  scope: GLOBAL
                  format: '<message>'
                  discord-format: '[Network] <name> <message>'
                  discord-message-format: '[<server>] <message>'
                """);
        var loader = new ConfigLoader();
        var config = loader.load(directory);
        assertEquals(2, config.channels.size());
        assertEquals("[Network] <name> <message>", config.formats.discordFormat("global"));
        assertTrue(config.formats.discordFormat("builders").contains("<channel>"));
        assertEquals("[G] <name>", config.discord.webhookFormat("builders").username());
        assertEquals("<message>", config.discord.webhookFormat("builders").message());
        assertEquals("[<server>] <message>", config.discord.webhookFormat("global").message());
        String migrated = Files.readString(path);
        assertTrue(migrated.contains("# keep this comment\n  discord-format:"));
        loader.load(directory);
        assertEquals(migrated, Files.readString(path));
        Files.writeString(path, migrated.replace("[Network] <name> <message>", "  "));
        assertThrows(IllegalArgumentException.class, () -> loader.load(directory));
    }

    @Test
    void defaultConfigUsesFreshSchemaAndDerivedPermissions() throws Exception {
        AppConfig config = new ConfigLoader().load(directory);
        String yaml = Files.readString(directory.resolve("config.yml"));
        String messages = Files.readString(directory.resolve("messages.yml"));

        assertTrue(yaml.contains("mariadb:"));
        assertTrue(yaml.contains("rabbitmq:"));
        assertEquals("local", config.defaultChannel);
        assertEquals(AppConfig.Channel.defaultDiscordFormat("global"), config.channels.getFirst().discordFormat);
        assertEquals(AppConfig.Channel.defaultDiscordFormat("local"), config.channels.getLast().discordFormat);
        assertFalse(config.mariadb.enabled);
        assertFalse(config.rabbitmq.enabled);
        assertEquals("moonbase.channel.global.send",
                config.channelDefinitions().getFirst().sendPermission());
        assertEquals("global", config.channelDefinitions().getFirst().id());
        assertTrue(config.channelDefinitions().getFirst().aliases().contains("g"));
        assertEquals("<green><bold>G</bold></green> <prefix><name><suffix> "
                        + "<color:#767676><bold>»</bold></color> <message>",
                config.channelDefinitions().getFirst().format());
        assertEquals("<prefix><name><suffix> <color:#767676><bold>»</bold></color> <message>",
                config.channelDefinitions().get(1).format());
        assertEquals("jdbc:mariadb://127.0.0.1:3306/moonbase", config.mariadb.jdbcUrl);
        assertEquals(8, config.mariadb.maximumPoolSize);
        assertEquals(2, config.mariadb.minimumIdle);
        assertEquals(10_000, config.mariadb.connectionTimeoutMillis);
        assertEquals(15_000, config.mariadb.socketTimeoutMillis);
        assertEquals(8, config.mariadb.workerThreads);
        assertEquals(1_024, config.mariadb.maxQueuedOperations);
        assertEquals(8, config.chat.maxPendingMessagesPerSender);
        assertEquals(5_000, config.chat.maxMessageAgeMillis);
        assertEquals(30_000, config.chat.maxDeliveryAgeMillis);
        assertTrue(yaml.contains("socket-timeout-millis: 15000"));
        assertTrue(yaml.contains("max-queued-operations: 1024"));
        assertEquals(new AppConfig.Formats().responsePrefix,
                config.formats.responsePrefix);
        assertEquals("<color:#767676>* </color><prefix><name><suffix> <message>",
                config.formats.me);
        assertEquals("<color:#e5c890><bold><mention></bold></color>",
                config.mentions.highlightFormat);
        assertEquals("<color:#8caaee>[<amount>x <item_name>]</color>",
                config.itemLinks.format);
        assertTrue(yaml.contains("notifications:"));
        assertTrue(yaml.contains("local-join: true"));
        assertTrue(yaml.contains("global-join: false"));
        assertTrue(yaml.contains("global-join: '<yellow><name> joined <server></yellow>'"));
        assertTrue(yaml.contains("join: '<yellow><name> joined the game</yellow>'"));
        assertTrue(yaml.contains("server-switch: '<yellow><user> left <old_server> and joined <new_server>.</yellow>'"));
        assertFalse(yaml.contains("response-prefix:"));
        assertTrue(messages.startsWith("# Moonbase's command responses use MiniMessage."));
        assertTrue(messages.indexOf("\nresponse-prefix: ") < messages.indexOf("\ngeneral:\n"));
        assertFalse(config.messages.templates().containsKey("response-prefix"));
        assertTrue(yaml.contains("coordinates:"));
        assertTrue(yaml.contains("placeholders: ['<coords>', '[coords]']"));
        assertEquals("<color:#8caaee>[<x>, <y>, <z>]</color>", config.coordinates.format);
        assertTrue(config.notifications.localJoin);
        assertTrue(config.notifications.localLeave);
        assertFalse(config.notifications.globalJoin);
        assertFalse(config.notifications.globalLeave);
        assertEquals("<yellow><name> left <server></yellow>", config.formats.globalLeave);
        assertEquals("<yellow><name> left the game</yellow>", config.formats.leave);
        assertEquals("<yellow><user> left <old_server> and joined <new_server>.</yellow>",
                config.formats.serverSwitch);
        assertTrue(messages.contains("no-permission:"));
        assertTrue(messages.contains("/me <action></hover></click> (maximum <max_length> characters)"));
        assertTrue(messages.contains("invite-received:"));
        assertTrue(messages.contains("invite-members:"));
        assertTrue(messages.contains("coordinate-failed:"));
        assertEquals("<red>Invalid command.</red>",
                config.messages.template(ResponseKey.ROOT_UNKNOWN));
    }

    @Test
    void bundledDefaultsMatchInCodeFallbacks() throws Exception {
        AppConfig bundled = new ConfigLoader().load(directory);
        AppConfig fallback = new AppConfig();

        assertEquals(fallback.defaultChannel, bundled.defaultChannel);
        assertEquals(fallback.notifications.globalJoin, bundled.notifications.globalJoin);
        assertEquals(fallback.notifications.globalLeave, bundled.notifications.globalLeave);
        assertEquals(fallback.mentions.highlightFormat, bundled.mentions.highlightFormat);
        assertEquals(fallback.itemLinks.format, bundled.itemLinks.format);
        assertEquals(fallback.coordinates.format, bundled.coordinates.format);
        assertEquals(fallback.mariadb.enabled, bundled.mariadb.enabled);
        assertEquals(fallback.rabbitmq.enabled, bundled.rabbitmq.enabled);
        assertEquals(fallback.formats.responsePrefix, bundled.formats.responsePrefix);
        assertEquals(fallback.formats.me, bundled.formats.me);
        assertEquals(fallback.formats.directIncoming, bundled.formats.directIncoming);
        assertEquals(fallback.formats.directOutgoing, bundled.formats.directOutgoing);
        assertEquals(fallback.formats.group, bundled.formats.group);
        assertEquals(fallback.formats.broadcast, bundled.formats.broadcast);
        assertEquals(fallback.formats.socialSpy, bundled.formats.socialSpy);
        assertEquals(fallback.formats.socialSpyDirect, bundled.formats.socialSpyDirect);
        assertEquals(fallback.formats.socialSpyDirect, bundled.formats.socialSpyDirect);
        assertEquals(fallback.formats.globalJoin, bundled.formats.globalJoin);
        assertEquals(fallback.formats.globalLeave, bundled.formats.globalLeave);
        assertEquals(fallback.formats.join, bundled.formats.join);
        assertEquals(fallback.formats.leave, bundled.formats.leave);
        assertEquals(fallback.formats.serverSwitch, bundled.formats.serverSwitch);
        assertEquals(fallback.announcements.settings(), bundled.announcements.settings());
        assertEquals(dev.tkkr.moonbase.utility.UtilityCommands.HELP, bundled.messages.templates().get("backend.help"));
    }

    @Test
    void crossServerRulesLoadFromTheTeleportSection() throws Exception {
        assertEquals(dev.tkkr.moonbase.velocity.link.CrossServerRules.DEFAULTS,
                new ConfigLoader().load(directory).utilities.crossServer());
        Path configPath = directory.resolve("config.yml");
        String bundled = Files.readString(configPath);
        Files.writeString(configPath, bundled.replace("      no-outgoing: []", "      no-outgoing: [Minigames]")
                .replace("      groups: {}", "      groups:\n        survival: [survival, survival-nether]")
                .replace("      check-compatibility: true", "      check-compatibility: false"));
        var rules = new ConfigLoader().load(directory).utilities.crossServer();
        assertEquals(java.util.Set.of("minigames"), rules.noOutgoing());
        assertEquals(java.util.Map.of("survival", "survival", "survival-nether", "survival"), rules.groups());
        assertEquals(false, rules.checkCompatibility());
        assertEquals(dev.tkkr.moonbase.velocity.link.CrossServerRules.Refusal.GROUP, rules.check("lobby", "survival"));

        Files.writeString(configPath, bundled.replace("      groups: {}",
                "      groups:\n        a: [lobby]\n        b: [lobby]"));
        var invalid = assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));
        assertEquals("utilities.teleport.cross-server.groups lists lobby in more than one group", invalid.getMessage());
    }

    @Test
    void announcementsAcceptTextOrMappingsAndRejectUnknownKeys() throws Exception {
        new ConfigLoader().load(directory);
        Path configPath = directory.resolve("config.yml");
        String bundled = Files.readString(configPath);
        Files.writeString(configPath, bundled.replace("  messages: []\n", """
                  messages:
                    - '<gray>Read the rules.</gray>'
                    - text: |
                        first
                        second
                      prefix: '[Vote] '
                      format: '<message>!'
                      servers: [Survival, lobby]
                    - text: only here
                      servers: creative
                """).replace("interval-seconds: 300", "interval-seconds: 45").replace("order: sequential", "order: random"));
        var announcements = new ConfigLoader().load(directory).announcements.settings();
        assertEquals(45, announcements.intervalSeconds());
        assertTrue(announcements.random());
        assertEquals(3, announcements.messages().size());
        var vote = announcements.messages().get(1);
        assertEquals(java.util.List.of("first", "second"), vote.lines());
        assertEquals("[Vote] ", vote.prefix());
        assertEquals("<message>!", vote.format());
        assertEquals(java.util.Set.of("survival", "lobby"), vote.servers());
        assertEquals(java.util.Set.of("creative"), announcements.messages().get(2).servers());

        Files.writeString(configPath, bundled.replace("  messages: []\n", """
                  messages:
                    - txt: typo
                """));
        var invalid = assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));
        assertEquals("announcements.messages entry 1 has unknown key txt; use text, prefix, format, or servers",
                invalid.getMessage());
        Files.writeString(configPath, bundled.replace("format: '<prefix><message>'", "format: '<prefix>'"));
        assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));
    }

    @Test
    void commandAliasesAcceptCommandsOrMappingsAndRejectConflicts() throws Exception {
        assertTrue(new ConfigLoader().load(directory).aliases().isEmpty());
        Path configPath = directory.resolve("config.yml");
        String bundled = Files.readString(configPath);
        Files.writeString(configPath, bundled.replace("command-aliases: {}\n", """
                command-aliases:
                  devmail:
                    usage: '<message...>'
                    run: 'mail send tkkr <message>'
                    permission: group.dev
                  hub: 'server lobby'
                """));
        var aliases = new ConfigLoader().load(directory).aliases();
        assertEquals(java.util.Optional.of("mail send tkkr hi"),
                aliases.get("devmail").orElseThrow().expand("hi"));
        assertEquals("group.dev", aliases.get("devmail").orElseThrow().permission());
        assertEquals(java.util.Optional.of("server lobby"), aliases.get("hub").orElseThrow().expand(""));

        Files.writeString(configPath, bundled.replace("command-aliases: {}\n", """
                command-aliases:
                  devmail:
                    command: 'mail send tkkr'
                """));
        var unknown = assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));
        assertEquals("command-aliases.devmail has unknown key command; use run, usage, or permission",
                unknown.getMessage());
        Files.writeString(configPath, bundled.replace("command-aliases: {}\n", """
                command-aliases:
                  g: 'say hi'
                """));
        assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));
    }

    @Test
    void utilitySettingsLoadFromNestedSectionsAndAreValidated() throws Exception {
        AppConfig defaults = new ConfigLoader().load(directory);
        assertEquals(dev.tkkr.moonbase.utility.UtilitySettings.DEFAULTS, defaults.utilities.settings());

        Path configPath = directory.resolve("config.yml");
        String bundled = Files.readString(configPath);
        Files.writeString(configPath, bundled.replace("delay-seconds: 0", "delay-seconds: 3")
                .replace("request-cooldown-seconds: 5", "request-cooldown-seconds: 12")
                .replace("limits: {}", "limits:\n      vip: 5")
                .replace("disabled-commands: []", "disabled-commands: [near]")
                .replace("sit-blocks: [stairs, slabs, carpets]", "sit-blocks: [slabs, smooth_stone]")
                .replace("item-blacklist: []", "item-blacklist: [bedrock]")
                .replace("safe-landing-radius: 3", "safe-landing-radius: 8")
                .replace("expiry-days: 30", "expiry-days: 0")
                .replace("combat-log-seconds: 15", "combat-log-seconds: 22")
                .replace("timezone: UTC", "timezone: Asia/Singapore")
                .replace("playtime-top-page-size: 10", "playtime-top-page-size: 20"));
        var configured = new ConfigLoader().load(directory).utilities.settings();
        assertEquals(3, configured.teleport().delaySeconds());
        assertEquals(12, configured.teleport().requestCooldownSeconds());
        assertEquals(8, configured.teleport().safeLandingRadius());
        assertEquals(0, configured.mail().expiryDays());
        assertEquals(22, configured.combatLogSeconds());
        assertEquals(java.util.Set.of("slabs", "minecraft:smooth_stone"), configured.sitBlocks());
        Files.writeString(configPath, bundled.replace("sit-blocks: [stairs, slabs, carpets]", "sit-blocks: [bad id]"));
        var badSeat = assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));
        assertTrue(badSeat.getMessage().contains("utilities.sit-blocks"));
        assertEquals("Asia/Singapore", configured.timezone().getId());
        assertEquals(20, configured.playtimeTopPageSize());
        assertEquals(java.util.Map.of("vip", 5), configured.homes().limits());
        assertTrue(configured.disabled("nearby") && configured.blacklisted("minecraft:bedrock"));

        Files.writeString(configPath, bundled.replace("combat-log-seconds: 15", "combat-log-seconds: -1"));
        var badTimer = assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));
        assertTrue(badTimer.getMessage().contains("utilities.combat-log-seconds"));

        Files.writeString(configPath, bundled.replace("near-radius: 200", "near-radius: 0"));
        var invalid = assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));
        assertEquals("utilities.near-radius must be between 1 and 1000", invalid.getMessage());

        Files.writeString(configPath, bundled.replace("timezone: UTC", "timezone: Not/AZone"));
        var badZone = assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));
        assertTrue(badZone.getMessage().contains("utilities.timezone"));
    }

    @Test
    void vanillaOverridesDefaultToEveryCommandAndCanBeReplacedPerServer() throws Exception {
        AppConfig defaults = new ConfigLoader().load(directory);
        assertEquals(java.util.Set.copyOf(dev.tkkr.moonbase.utility.UtilityCommands.VANILLA_OVERRIDES),
                defaults.utilities.vanillaOverrides("lobby"));

        Path configPath = directory.resolve("config.yml");
        Files.writeString(configPath, Files.readString(configPath).replace("server-vanilla-overrides: {}",
                "server-vanilla-overrides:\n    creative: [gamemode]\n    minigames: []"));
        AppConfig configured = new ConfigLoader().load(directory);
        assertEquals(java.util.Set.of("gamemode"), configured.utilities.vanillaOverrides("creative"));
        assertTrue(configured.utilities.vanillaOverrides("minigames").isEmpty());
        assertEquals(dev.tkkr.moonbase.utility.UtilityCommands.VANILLA_OVERRIDES.size(),
                configured.utilities.vanillaOverrides("survival").size());

        Files.writeString(configPath, Files.readString(configPath).replace("creative: [gamemode]", "creative: [kill]"));
        assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));
    }

    @Test
    void existingConfigsAndMessagesReceiveMissingKeysWithoutOverwritingValues() throws Exception {
        new ConfigLoader().load(directory);
        Path configPath = directory.resolve("config.yml");
        String oldSocialSpy = "<color:#767676><bold>SS</bold> [<target>]</color> "
                + "<prefix><name><suffix><color:#767676><bold>»</bold></color> <message>";
        String oldConfig = Files.readString(configPath).replace(
                "notifications:\n"
                        + "  # Viewers with moonbase.bypass.global_player_notifications always receive global\n"
                        + "  # network join/leave notices and server-switch notices from every server.\n"
                        + "  local-join: true\n"
                        + "  local-leave: true\n"
                        + "  global-join: false\n"
                        + "  global-leave: false\n\n", "")
                .replace("coordinates:\n"
                        + "  enabled: true\n"
                        + "  placeholders: ['<coords>', '[coords]']\n"
                        + "  # Available format placeholders: <x>, <y>, <z>, <world>, and <server>.\n"
                        + "  format: '<color:#8caaee>[<x>, <y>, <z>]</color>'\n"
                        + "  response-timeout-millis: 1500\n\n", "")
                .replace("  me: '<color:#767676>* </color><prefix><name><suffix> <message>'\n", "")
                .replaceFirst("(?m)^  social-spy: .*$", "  social-spy: '" + oldSocialSpy + "'")
                .replace("  global-join: '<yellow><name> joined <server></yellow>'\n",
                        "  global-join: ''\n")
                .replace("  global-leave: '<yellow><name> left <server></yellow>'\n",
                        "  global-leave: ''\n")
                .replace("  join: '<yellow><name> joined the game</yellow>'\n", "")
                .replace("  leave: '<yellow><name> left the game</yellow>'\n", "")
                .replace("  # Sent once per server switch, only to viewers with\n"
                        + "  # moonbase.bypass.global_player_notifications. Placeholders: <user> (or <name>),\n"
                        + "  # <old_server>, and <new_server>.\n"
                        + "  server-switch: '<yellow><user> left <old_server> and joined <new_server>.</yellow>'\n",
                        "");
        Files.writeString(configPath, oldConfig);
        Path messagesPath = directory.resolve("messages.yml");
        String oldMessages = Files.readString(messagesPath).replace(
                "me:\n"
                        + "  player-only: '<red>Only players can use /me.</red>'\n"
                        + "  usage: '<red>Usage: /me <action> (maximum <max_length> characters)</red>'\n\n",
                "")
                .replace("  active-set-other: '<green>Set <player>''s active channel to <channel>.</green>'\n", "")
                .replace("  active-set-forced: '<green>Your active channel was set to <channel>.</green>'\n", "")
                .replace("  target-offline: '<red>That player is not online.</red>'\n", "")
                .replace("  target-not-ready: '<red>That player''s chat data is not ready.</red>'\n", "")
                .replace("  status-owner: '<gray>Owner: <owner></gray>'\n", "")
                .replace("  status-members: '<gray>Members: <members></gray>'\n", "")
                .replace("  status-invited-tag: '<dark_gray> [invited]</dark_gray>'\n", "")
                .replace("  status-offline-tag: '<dark_gray> (offline)</dark_gray>'\n", "")
                .replace("  list-public-entry: '<dark_gray> • </dark_gray><aqua><group></aqua> <button>'\n", "")
                .replace("  list-owner: '<dark_gray>· Owner:</dark_gray> <owner> '\n", "")
                .replace("  invite-members: '<gray>Current members: <members></gray>'\n", "")
                .replace("  invite-members-unavailable: '<gray>Current members are temporarily unavailable.</gray>'\n", "")
                .replace("  member-joined: '<green><player> joined <group>.</green>'\n", "")
                .replace("  coordinate-failed: '<red>Your coordinates could not be shared. Please try again.</red>'\n", "");
        Files.writeString(messagesPath, oldMessages);

        AppConfig upgraded = new ConfigLoader().load(directory);

        assertEquals("<color:#767676>* </color><prefix><name><suffix> <message>",
                upgraded.formats.me);
        assertEquals(oldSocialSpy, upgraded.formats.socialSpy);
        assertEquals("<yellow><name> joined <server></yellow>",
                upgraded.formats.globalJoin);
        assertEquals("<yellow><name> left <server></yellow>",
                upgraded.formats.globalLeave);
        assertEquals("<yellow><name> joined the game</yellow>", upgraded.formats.join);
        assertEquals("<yellow><name> left the game</yellow>", upgraded.formats.leave);
        assertEquals("<yellow><user> left <old_server> and joined <new_server>.</yellow>",
                upgraded.formats.serverSwitch);
        assertTrue(upgraded.notifications.localJoin);
        assertTrue(upgraded.notifications.localLeave);
        assertFalse(upgraded.notifications.globalJoin);
        assertFalse(upgraded.notifications.globalLeave);
        assertTrue(upgraded.coordinates.enabled);
        assertEquals(java.util.List.of("<coords>", "[coords]"),
                upgraded.coordinates.placeholders);
        assertEquals("<color:#8caaee>[<x>, <y>, <z>]</color>",
                upgraded.coordinates.format);
        assertEquals("<red>Usage: <click:suggest_command:\"/me \"><hover:show_text:\"Click to fill in /me\">"
                        + "/me <action></hover></click> (maximum <max_length> characters)</red>",
                upgraded.messages.template(ResponseKey.ME_USAGE));
        assertEquals("<red>Your coordinates could not be shared. Please try again.</red>",
                upgraded.messages.template(ResponseKey.FEEDBACK_COORDINATE_FAILED));
        assertEquals("<green>Set <player>'s active channel to <channel>.</green>",
                upgraded.messages.template(ResponseKey.CHANNEL_ACTIVE_SET_OTHER));
        assertEquals("<gray>Owner: <owner></gray>",
                upgraded.messages.template(ResponseKey.GROUP_STATUS_OWNER));
        assertEquals("<dark_gray> [invited]</dark_gray>",
                upgraded.messages.template(ResponseKey.GROUP_STATUS_INVITED_TAG));
        assertEquals("<dark_gray> (offline)</dark_gray>",
                upgraded.messages.template(ResponseKey.GROUP_STATUS_OFFLINE_TAG));
        assertEquals("<dark_gray> • </dark_gray><aqua><group></aqua> <button>",
                upgraded.messages.template(ResponseKey.GROUP_LIST_PUBLIC_ENTRY));
        assertEquals("<gray>Groups:</gray>",
                upgraded.messages.template(ResponseKey.GROUP_LIST_HEADING_ALL));
        assertEquals("<dark_gray> • </dark_gray><aqua><group></aqua> "
                        + "<dark_gray>(<visibility>)</dark_gray> <button>",
                upgraded.messages.template(ResponseKey.GROUP_LIST_ENTRY));
        assertEquals("<dark_gray>· Owner:</dark_gray> <owner> ",
                upgraded.messages.template(ResponseKey.GROUP_LIST_OWNER));
        assertEquals("<gray>Current members: <members></gray>",
                upgraded.messages.template(ResponseKey.GROUP_INVITE_MEMBERS));
        assertEquals("<gray>Current members are temporarily unavailable.</gray>",
                upgraded.messages.template(ResponseKey.GROUP_INVITE_MEMBERS_UNAVAILABLE));
        assertEquals("<green><player> joined <group>.</green>",
                upgraded.messages.template(ResponseKey.GROUP_MEMBER_JOINED));
        String updatedConfig = Files.readString(configPath);
        String updatedMessages = Files.readString(messagesPath);
        assertTrue(updatedConfig.contains("notifications:"));
        assertTrue(updatedConfig.contains("# Available format placeholders"));
        assertTrue(updatedConfig.contains(oldSocialSpy));
        assertTrue(updatedMessages.contains("coordinate-failed:"));
        new ConfigLoader().load(directory);
        assertEquals(updatedConfig, Files.readString(configPath));
        assertEquals(updatedMessages, Files.readString(messagesPath));
    }

    @Test
    void responsePrefixLeftInConfigMovesToTheTopOfMessages() throws Exception {
        new ConfigLoader().load(directory);
        Path configPath = directory.resolve("config.yml");
        Path messagesPath = directory.resolve("messages.yml");
        String bundledMessages = Files.readString(messagesPath);
        Files.writeString(messagesPath, "# Command responses use MiniMessage.\n"
                + bundledMessages.substring(bundledMessages.indexOf("general:\n")));
        Files.writeString(configPath, Files.readString(configPath).replace("formats:\n",
                "formats:\n"
                        + "  # Prepended to every command response.\n"
                        + "  response-prefix: '<red>MB</red> '\n"));

        AppConfig upgraded = new ConfigLoader().load(directory);

        assertEquals("<red>MB</red> ", upgraded.formats.responsePrefix);
        assertFalse(upgraded.messages.templates().containsKey("response-prefix"));
        String config = Files.readString(configPath);
        String messages = Files.readString(messagesPath);
        assertFalse(config.contains("response-prefix"), config);
        assertTrue(config.contains("\nformats:\n"));
        assertTrue(messages.startsWith("# Prepended to every command response. Set to"),
                messages);
        assertTrue(messages.contains("response-prefix: '<red>MB</red> '\n\n# Command responses use MiniMessage."
                + "\ngeneral:"), messages);
        new ConfigLoader().load(directory);
        assertEquals(config, Files.readString(configPath));
        assertEquals(messages, Files.readString(messagesPath));
    }

    @Test
    void responsePrefixLeftInConfigIsKeptWhenMessagesIsMissing() throws Exception {
        new ConfigLoader().load(directory);
        Path configPath = directory.resolve("config.yml");
        Files.writeString(configPath, Files.readString(configPath).replace("formats:\n",
                "formats:\n  response-prefix: '<red>MB</red> '\n"));
        Files.delete(directory.resolve("messages.yml"));

        AppConfig upgraded = new ConfigLoader().load(directory);

        assertEquals("<red>MB</red> ", upgraded.formats.responsePrefix);
        assertFalse(Files.readString(configPath).contains("response-prefix"));
        String messages = Files.readString(directory.resolve("messages.yml"));
        assertTrue(messages.startsWith("# Moonbase's command responses use MiniMessage."), messages);
        assertTrue(messages.contains("\nresponse-prefix: '<red>MB</red> '\n"), messages);
    }

    @Test
    void responsePrefixInConfigIsIgnoredOnceMessagesHasIt() throws Exception {
        new ConfigLoader().load(directory);
        Path configPath = directory.resolve("config.yml");
        String config = Files.readString(configPath).replace("formats:\n",
                "formats:\n  response-prefix: 'stale'\n");
        Files.writeString(configPath, config);

        AppConfig loaded = new ConfigLoader().load(directory);

        assertEquals(new AppConfig.Formats().responsePrefix, loaded.formats.responsePrefix);
        assertEquals(config, Files.readString(configPath));
    }

    @Test
    void unchangedEarlierSocialSpyFormatGainsItsSpace() throws Exception {
        new ConfigLoader().load(directory);
        Path configPath = directory.resolve("config.yml");
        Files.writeString(configPath, Files.readString(configPath).replaceFirst("(?m)^  social-spy: .*$",
                "  social-spy: '<color:#767676><bold>SS</bold> [<target> @ <server>]</color> "
                        + "<prefix><name><suffix><color:#767676><bold>»</bold></color> <message>'"));

        AppConfig upgraded = new ConfigLoader().load(directory);

        assertEquals(new AppConfig.Formats().socialSpy, upgraded.formats.socialSpy);
        assertTrue(Files.readString(configPath).contains("<suffix> <color:#767676><bold>»</bold></color>"));
    }

    @Test
    void upgradesTheOldItemLimitAndKeepsCustomLimits() throws Exception {
        var loader = new ConfigLoader();
        var file = directory.resolve("config.yml");
        Files.writeString(file, "utilities:\n  max-item-amount: 64\n");
        assertEquals(2304, loader.load(directory).utilities.settings().maxItemAmount());
        String upgraded = Files.readString(file);
        assertTrue(upgraded.contains("max-item-amount: 2304"));
        Files.writeString(file, upgraded.replace("max-item-amount: 2304", "max-item-amount: 128"));
        assertEquals(128, loader.load(directory).utilities.settings().maxItemAmount());
        Files.writeString(file, upgraded.replace("max-item-amount: 2304", "max-item-amount: 2305"));
        assertThrows(IllegalArgumentException.class, () -> loader.load(directory));
    }

    @Test
    void unchangedEarlierVanillaOverridesGainHelpAndCustomListsAreKept() throws Exception {
        new ConfigLoader().load(directory);
        Path configPath = directory.resolve("config.yml");
        String current = Files.readString(configPath);
        Files.writeString(configPath, current.replaceFirst("(?m)^  vanilla-overrides: .*$",
                "  vanilla-overrides: [gamemode, give, time, weather, clear, xp, enchant, tp, list]"));

        AppConfig upgraded = new ConfigLoader().load(directory);

        assertTrue(upgraded.utilities.vanillaOverrides("lobby").contains("help"));
        assertTrue(Files.readString(configPath).contains("vanilla-overrides: [gamemode, give, time, weather, clear, "
                + "xp, enchant, tp, list, help]"), Files.readString(configPath));

        Files.writeString(configPath, Files.readString(configPath).replaceFirst("(?m)^  vanilla-overrides: .*$",
                "  vanilla-overrides: [gamemode, tp]"));
        assertEquals(java.util.Set.of("gamemode", "tp"),
                new ConfigLoader().load(directory).utilities.vanillaOverrides("lobby"));
    }

    @Test
    void unchangedEarlierMessageDefaultsAreUpgradedAndCustomValuesKept() throws Exception {
        new ConfigLoader().load(directory);
        Path messagesPath = directory.resolve("messages.yml");
        String current = Files.readString(messagesPath);
        Files.writeString(messagesPath, current
                .replaceFirst("(?m)^  alert-usage: .*$", "  alert-usage: '<yellow>Use /alert show|countdown (seconds) (colour) (outputs) (message) or /alert stop.</yellow>'")
                .replaceFirst("(?m)^  seen-offline: .*$", "  seen-offline: '<gray>Player <player> has been offline since <date> (UTC), last seen on <server>.</gray>'")
                .replaceFirst("(?m)^  whois-offline: .*$", "  whois-offline: '<gray>Last seen at <date>.</gray>'")
                .replaceFirst("(?m)^  request-accept-hint: .*$", "  request-accept-hint: '<gray>To teleport, type /tpaccept.</gray>'")
                .replaceFirst("(?m)^  request-deny-hint: .*$", "  request-deny-hint: '<gray>Custom deny.</gray>'"));

        AppConfig config = new ConfigLoader().load(directory);

        assertEquals(dev.tkkr.moonbase.utility.Alert.USAGE, config.messages.templates().get("backend.alert-usage"));
        assertTrue(config.messages.templates().get("backend.seen-offline").contains("<relative> (<time> <timezone>)"));
        assertEquals("<gray>Last seen at <date>.</gray>", config.messages.templates().get("backend.whois-offline"));
        assertTrue(config.messages.templates().get("backend.request-accept-hint")
                .contains("<click:run_command:\"/tpaccept <player>\">"));
        assertEquals("<gray>Custom deny.</gray>", config.messages.templates().get("backend.request-deny-hint"));
        assertTrue(Files.readString(messagesPath).contains("<gray>Custom deny.</gray>"));
    }

    @Test
    void channelAliasesCannotReplaceRegisteredCommands() throws Exception {
        var config = new ConfigLoader().load(directory);
        for (String alias : java.util.List.of("moonbase", "friend", "pt", "sbc")) {
            config.channels.getFirst().aliases = java.util.List.of(alias);
            assertEquals("Configured channel conflicts with /" + alias,
                    assertThrows(IllegalArgumentException.class, config::validate).getMessage());
        }
    }

    @Test
    void permissionNodesFollowFixedScheme() {
        assertEquals("moonbase.command.broadcast", Permissions.command("Broadcast"));
        assertEquals("moonbase.command.channel.others", Permissions.CHANNEL_OTHERS);
        assertEquals("moonbase.channel.staff_chat.receive", Permissions.channelReceive("Staff-Chat"));
        assertEquals("moonbase.bypass.private_groups", Permissions.BYPASS_PRIVATE_GROUPS);
        assertEquals("moonbase.bypass.group_join_notifications",
                Permissions.BYPASS_GROUP_JOIN_NOTIFICATIONS);
        assertEquals("moonbase.bypass.global_player_notifications",
                Permissions.BYPASS_GLOBAL_PLAYER_NOTIFICATIONS);
        assertEquals("moonbase.format.dark_blue", Permissions.format("dark-blue"));
    }
}
