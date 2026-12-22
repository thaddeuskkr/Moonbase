package dev.tkkr.moonbase.velocity.config;

import com.fasterxml.jackson.annotation.JsonIgnore;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.ChatPolicy;
import dev.tkkr.moonbase.velocity.Permissions;

import java.time.Duration;
import dev.tkkr.moonbase.utility.UtilityCommands;
import dev.tkkr.moonbase.utility.UtilitySettings;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class AppConfig {
    public String instanceId = "velocity-1";
    public String defaultChannel = "local";
    public BackendLink backendLink = new BackendLink();
    public DiscordSettings discord = new DiscordSettings();
    public Utilities utilities = new Utilities();
    public CommandRestrictions commandRestrictions = new CommandRestrictions();
    /** Each entry is the command to run, or a mapping with {@code run} and any of {@code usage} and {@code permission}. */
    public Map<String, Object> commandAliases = new LinkedHashMap<>();
    @JsonIgnore
    private dev.tkkr.moonbase.utility.CommandAliases aliases = dev.tkkr.moonbase.utility.CommandAliases.NONE;
    public Announcements announcements = new Announcements();
    public Chat chat = new Chat();
    public Notifications notifications = new Notifications();
    public Mentions mentions = new Mentions();
    public ItemLinks itemLinks = new ItemLinks();
    public Coordinates coordinates = new Coordinates();
    public ExternalPlaceholders externalPlaceholders = new ExternalPlaceholders();
    public MariaDb mariadb = new MariaDb();
    public RabbitMq rabbitmq = new RabbitMq();
    public LibertyBans libertyBans = new LibertyBans();
    public Formats formats = new Formats();
    public List<Channel> channels = new ArrayList<>();
    @JsonIgnore
    public ResponseMessages messages;

    /** The checked {@code command-aliases}; {@link #validate()} builds them. */
    public dev.tkkr.moonbase.utility.CommandAliases aliases() {
        return aliases;
    }

    private static dev.tkkr.moonbase.utility.CommandAliases aliases(Map<String, Object> entries,
                                                                     Set<String> channels) {
        if (entries == null) {
            throw new IllegalArgumentException("command-aliases cannot be empty; use {}");
        }
        List<dev.tkkr.moonbase.utility.CommandAliases.Alias> aliases = new ArrayList<>();
        for (var entry : entries.entrySet()) {
            String name = entry.getKey();
            String where = "command-aliases." + name;
            Object value = entry.getValue();
            if (value instanceof String run) {
                aliases.add(dev.tkkr.moonbase.utility.CommandAliases.alias(name, null, run, null));
                continue;
            }
            if (!(value instanceof Map<?, ?> fields)) {
                throw new IllegalArgumentException(where + " must be a command or a mapping with run");
            }
            for (var field : fields.entrySet()) {
                if (!Set.of("run", "usage", "permission").contains(String.valueOf(field.getKey()))) {
                    throw new IllegalArgumentException(where + " has unknown key " + field.getKey()
                            + "; use run, usage, or permission");
                }
                if (field.getValue() != null && !(field.getValue() instanceof String)) {
                    throw new IllegalArgumentException(where + "." + field.getKey() + " must be text");
                }
            }
            aliases.add(dev.tkkr.moonbase.utility.CommandAliases.alias(name, (String) fields.get("usage"),
                    (String) fields.get("run"), (String) fields.get("permission")));
        }
        return new dev.tkkr.moonbase.utility.CommandAliases(aliases, channels);
    }

    /** Rules for commands from any plugin, mod, or vanilla. Each linked backend and Velocity apply them to their own. */
    public static final class CommandRestrictions {
        public List<String> disabled = new ArrayList<>();
        public List<String> disabledPlugins = new ArrayList<>();
        public List<String> hidden = new ArrayList<>();
        @JsonIgnore
        private dev.tkkr.moonbase.utility.CommandRestrictions validated =
                dev.tkkr.moonbase.utility.CommandRestrictions.NONE;

        /** The checked rules; {@link #validate()} builds them. */
        public dev.tkkr.moonbase.utility.CommandRestrictions settings() {
            return validated;
        }

        void validate() {
            if (disabled == null || disabledPlugins == null || hidden == null) {
                throw new IllegalArgumentException("command-restrictions lists cannot be empty; use []");
            }
            validated = new dev.tkkr.moonbase.utility.CommandRestrictions(new java.util.HashSet<>(disabled),
                    new java.util.HashSet<>(disabledPlugins), new java.util.HashSet<>(hidden));
        }
    }

    /**
     * Scheduled announcements. Each entry of {@code messages} is either the text or a mapping with {@code text} and
     * any of {@code prefix}, {@code format}, and {@code servers}.
     */
    public static final class Announcements {
        private static final dev.tkkr.moonbase.utility.Announcements DEFAULTS =
                dev.tkkr.moonbase.utility.Announcements.DISABLED;
        public boolean enabled = DEFAULTS.enabled();
        public int intervalSeconds = DEFAULTS.intervalSeconds();
        public String order = "sequential";
        public int minPlayers = DEFAULTS.minimumPlayers();
        public String prefix = DEFAULTS.prefix();
        public String format = DEFAULTS.format();
        public List<Object> messages = new ArrayList<>();
        @JsonIgnore
        private dev.tkkr.moonbase.utility.Announcements validated;

        /** The checked settings; {@link #validate()} builds them. */
        public dev.tkkr.moonbase.utility.Announcements settings() {
            if (validated == null) {
                validate();
            }
            return validated;
        }

        void validate() {
            if (messages == null) {
                throw new IllegalArgumentException("announcements.messages cannot be null; use []");
            }
            List<dev.tkkr.moonbase.utility.Announcements.Entry> entries = new ArrayList<>();
            for (int index = 0; index < messages.size(); index++) {
                entries.add(entry(messages.get(index), index + 1));
            }
            validated = new dev.tkkr.moonbase.utility.Announcements(enabled, intervalSeconds,
                    dev.tkkr.moonbase.utility.Announcements.random(order), minPlayers, prefix, format, entries);
        }

        private static dev.tkkr.moonbase.utility.Announcements.Entry entry(Object value, int number) {
            String where = "announcements.messages entry " + number;
            if (value instanceof String text) {
                return new dev.tkkr.moonbase.utility.Announcements.Entry(text);
            }
            if (!(value instanceof Map<?, ?> fields)) {
                throw new IllegalArgumentException(where + " must be text or a mapping with text");
            }
            for (Object key : fields.keySet()) {
                if (!Set.of("text", "prefix", "format", "servers").contains(String.valueOf(key))) {
                    throw new IllegalArgumentException(where + " has unknown key " + key
                            + "; use text, prefix, format, or servers");
                }
            }
            Object text = fields.get("text");
            Object prefix = fields.get("prefix");
            Object format = fields.get("format");
            Object servers = fields.get("servers");
            if (!(text instanceof String) || (prefix != null && !(prefix instanceof String))
                    || (format != null && !(format instanceof String))) {
                throw new IllegalArgumentException(where + " needs text, and its prefix and format must be text");
            }
            Set<String> names = new java.util.HashSet<>();
            if (servers instanceof String single) {
                names.add(single);
            } else if (servers instanceof List<?> list) {
                for (Object server : list) {
                    if (!(server instanceof String name) || name.isBlank()) {
                        throw new IllegalArgumentException(where + " servers must be server names");
                    }
                    names.add(name);
                }
            } else if (servers != null) {
                throw new IllegalArgumentException(where + " servers must be a list of server names");
            }
            return new dev.tkkr.moonbase.utility.Announcements.Entry((String) text, (String) prefix,
                    (String) format, names);
        }
    }

    public static final class BackendLink {
        public boolean enabled;
        public String bindHost = "127.0.0.1";
        public int port = 25765;
        public Set<String> limboServers = Set.of();

        private void validate() {
            if (bindHost == null || bindHost.isBlank() || port < 1 || port > 65535) {
                throw new IllegalArgumentException("Invalid backend-link bind address");
            }
            if (limboServers == null || limboServers.stream().anyMatch(name -> name == null || name.isBlank())) {
                throw new IllegalArgumentException("backend-link.limbo-servers must be a list of server names");
            }
            limboServers = limboServers.stream().map(name -> name.strip().toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
        }
    }

    public static final class Utilities {
        private static final UtilitySettings DEFAULTS = UtilitySettings.DEFAULTS;
        public boolean enabled = true;
        public List<String> disabledCommands = new ArrayList<>();
        public List<String> vanillaOverrides = new ArrayList<>(UtilityCommands.VANILLA_OVERRIDES);
        public Map<String, List<String>> serverVanillaOverrides = new LinkedHashMap<>();
        public Teleport teleport = new Teleport();
        public Homes homes = new Homes();
        public Warps warps = new Warps();
        public int nearRadius = DEFAULTS.nearRadius();
        public int maxWalkSpeed = DEFAULTS.maxWalkSpeed();
        public int maxFlySpeed = DEFAULTS.maxFlySpeed();
        public int maxItemAmount = DEFAULTS.maxItemAmount();
        public List<String> sitBlocks = new ArrayList<>(DEFAULTS.sitBlocks());
        public List<String> itemBlacklist = new ArrayList<>();
        public boolean repairEnchanted = DEFAULTS.repairEnchanted();
        public List<String> motd = new ArrayList<>(DEFAULTS.motd());
        public List<String> rules = new ArrayList<>(DEFAULTS.rules());
        public boolean motdOnJoin = DEFAULTS.motdOnJoin();
        public Mail mail = new Mail();
        public List<String> preferencesOff = new ArrayList<>();
        public static final class SettingsMenu {
            public boolean enabled = true;
            public String title = DEFAULTS.menu().title();
            public int columns = DEFAULTS.menu().columns();
            public boolean quickActions;
            public boolean serverLinks;
            public List<String> buttons = DEFAULTS.menu().buttons();

            dev.tkkr.moonbase.utility.DialogSettings settings() {
                return new dev.tkkr.moonbase.utility.DialogSettings(enabled, title, columns, quickActions, serverLinks, buttons);
            }
        }

        public SettingsMenu settingsMenu = new SettingsMenu();
        public int afkSeconds = DEFAULTS.afkSeconds();
        public int combatLogSeconds = DEFAULTS.combatLogSeconds();
        public String timezone = DEFAULTS.timezone().getId();
        public int groupHomeLimit = DEFAULTS.groupHomeLimit();
        public int groupInviteMinutes = DEFAULTS.groupInviteMinutes();
        public int playtimeTopPageSize = DEFAULTS.playtimeTopPageSize();
        @JsonIgnore
        private UtilitySettings settings = DEFAULTS;

        public static final class Teleport {
            public int requestTimeoutSeconds = DEFAULTS.teleport().requestTimeoutSeconds();
            public int requestCooldownSeconds = DEFAULTS.teleport().requestCooldownSeconds();
            public int delaySeconds = DEFAULTS.teleport().delaySeconds();
            public boolean cancelOnMove = DEFAULTS.teleport().cancelOnMove();
            public int cooldownSeconds = DEFAULTS.teleport().cooldownSeconds();
            public boolean backOnDeath = DEFAULTS.teleport().backOnDeath();
            public boolean safeLanding = DEFAULTS.teleport().safeLanding();
            public int safeLandingRadius = DEFAULTS.teleport().safeLandingRadius();
            public CrossServer crossServer = new CrossServer();
        }

        /** Velocity's rules for teleports between servers. Backends never receive them. */
        public static final class CrossServer {
            public boolean enabled = true;
            public List<String> noOutgoing = new ArrayList<>();
            public List<String> noIncoming = new ArrayList<>();
            public Map<String, List<String>> groups = new LinkedHashMap<>();
            public boolean checkCompatibility = true;
        }

        public static final class Mail {
            public int maxMessages = DEFAULTS.mail().maxMessages();
            public int maxPerSender = DEFAULTS.mail().maxPerSender();
            public int expiryDays = DEFAULTS.mail().expiryDays();
            public int sendCooldownSeconds = DEFAULTS.mail().sendCooldownSeconds();
        }

        public static final class Homes {
            public int defaultLimit = DEFAULTS.homes().defaultLimit();
            public Map<String, Integer> limits = new LinkedHashMap<>();
            public boolean bedOrSpawnFallback = DEFAULTS.homes().bedOrSpawnFallback();
        }

        public static final class Warps {
            public boolean perWarpPermissions = DEFAULTS.perWarpPermissions();
        }

        @JsonIgnore
        private dev.tkkr.moonbase.velocity.link.CrossServerRules crossServerRules =
                dev.tkkr.moonbase.velocity.link.CrossServerRules.DEFAULTS;

        /** The validated utility settings that Velocity applies and sends to linked backends. */
        public UtilitySettings settings() {
            return settings;
        }

        /** The validated rules for teleports between servers, which only Velocity applies. */
        public dev.tkkr.moonbase.velocity.link.CrossServerRules crossServer() {
            return crossServerRules;
        }

        /** The vanilla commands Moonbase replaces on {@code server}, from its entry or the network default. */
        public Set<String> vanillaOverrides(String server) {
            List<String> names = serverVanillaOverrides.getOrDefault(server, vanillaOverrides);
            return names.stream().map(name -> name.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        }

        void validate() {
            if (vanillaOverrides == null || serverVanillaOverrides == null
                    || serverVanillaOverrides.values().stream().anyMatch(java.util.Objects::isNull)) {
                throw new IllegalArgumentException("utilities.vanilla-overrides and its server entries must be lists");
            }
            java.util.stream.Stream.concat(vanillaOverrides.stream(),
                            serverVanillaOverrides.values().stream().flatMap(List::stream))
                    .filter(name -> !UtilityCommands.VANILLA_OVERRIDES.contains(name.toLowerCase(Locale.ROOT)))
                    .findFirst().ifPresent(name -> {
                        throw new IllegalArgumentException("utilities.vanilla-overrides cannot include " + name
                                + "; use " + String.join(", ", UtilityCommands.VANILLA_OVERRIDES));
                    });
            if (preferencesOff == null || disabledCommands == null || teleport == null || homes == null || homes.limits == null || warps == null
                    || sitBlocks == null || itemBlacklist == null || motd == null || rules == null || mail == null) {
                throw new IllegalArgumentException("utilities settings cannot be empty; remove a key to use its default");
            }
            try {
                settings = new UtilitySettings(new java.util.HashSet<>(disabledCommands),
                        new UtilitySettings.Teleport(teleport.requestTimeoutSeconds, teleport.requestCooldownSeconds,
                                teleport.delaySeconds, teleport.cancelOnMove, teleport.cooldownSeconds,
                                teleport.backOnDeath, teleport.safeLanding, teleport.safeLandingRadius),
                        new UtilitySettings.Homes(homes.defaultLimit, homes.limits, homes.bedOrSpawnFallback),
                        warps.perWarpPermissions, nearRadius, maxWalkSpeed, maxFlySpeed, maxItemAmount,
                        new java.util.HashSet<>(itemBlacklist), repairEnchanted, motd, rules, motdOnJoin,
                        new UtilitySettings.Mail(mail.maxMessages, mail.maxPerSender, mail.expiryDays,
                                mail.sendCooldownSeconds),
                        playtimeTopPageSize, groupInviteMinutes, groupHomeLimit, new java.util.HashSet<>(preferencesOff),
                        UtilitySettings.parseTimezone(timezone), afkSeconds, combatLogSeconds,
                        new java.util.HashSet<>(sitBlocks), settingsMenu.settings());
            } catch (IllegalArgumentException | NullPointerException invalid) {
                throw new IllegalArgumentException("utilities." + invalid.getMessage(), invalid);
            }
            if (teleport.crossServer == null) {
                throw new IllegalArgumentException("utilities.teleport.cross-server cannot be empty");
            }
            try {
                var cross = teleport.crossServer;
                crossServerRules = dev.tkkr.moonbase.velocity.link.CrossServerRules.of(cross.enabled, cross.noOutgoing,
                        cross.noIncoming, cross.groups, cross.checkCompatibility);
            } catch (IllegalArgumentException | NullPointerException invalid) {
                throw new IllegalArgumentException("utilities.teleport." + invalid.getMessage(), invalid);
            }
        }
    }

    public void validate() {
        backendLink.validate();
        if (utilities == null) {
            throw new IllegalArgumentException("utilities cannot be empty");
        }
        utilities.validate();
        if (commandRestrictions == null) {
            throw new IllegalArgumentException("command-restrictions cannot be empty");
        }
        commandRestrictions.validate();
        if (announcements == null) {
            throw new IllegalArgumentException("announcements cannot be empty");
        }
        announcements.validate();
        if (instanceId == null || instanceId.isBlank()) {
            throw new IllegalArgumentException("instance-id cannot be blank");
        }
        if (channels.isEmpty()) {
            throw new IllegalArgumentException("At least one channel must be configured");
        }
        ChannelRegistry registry = new ChannelRegistry(channelDefinitions());
        formats.discordByChannel = channels.stream().collect(Collectors.toUnmodifiableMap(
                channel -> channel.id.toLowerCase(Locale.ROOT), Channel::checkedDiscordFormat));
        discord.setWebhookFormats(channels);
        discord.validate(registry, System::getenv);
        ChannelDefinition configuredDefault = registry.find(defaultChannel)
                .orElseThrow(() -> new IllegalArgumentException(
                        "default-channel must name a configured channel or alias"));
        defaultChannel = configuredDefault.id();
        Set<String> channelNames = new java.util.HashSet<>();
        registry.all().forEach(channel -> {
            channelNames.add(channel.id());
            channelNames.addAll(channel.aliases());
        });
        for (String name : channelNames) {
            if (dev.tkkr.moonbase.utility.CommandAliases.RESERVED.contains(name)
                    && !Set.of("local", "global", "l", "g").contains(name)) {
                throw new IllegalArgumentException("Configured channel conflicts with /" + name);
            }
        }
        // Leave /discord available for a configured invite alias when the bot is disabled.
        if (discord.botEnabled && !channelNames.add("discord")) {
            throw new IllegalArgumentException("Configured channel conflicts with /discord");
        }
        aliases = aliases(commandAliases, channelNames);
        if (mariadb.enabled && (mariadb.jdbcUrl == null
                || !mariadb.jdbcUrl.startsWith("jdbc:mariadb://"))) {
            throw new IllegalArgumentException("mariadb.jdbc-url must be a MariaDB JDBC URL");
        }
        if (mariadb.enabled && (mariadb.username == null || mariadb.username.isBlank())) {
            throw new IllegalArgumentException("mariadb.username cannot be blank");
        }
        if (mariadb.tablePrefix == null || !mariadb.tablePrefix.matches("[A-Za-z0-9_]{1,32}")) {
            throw new IllegalArgumentException(
                    "mariadb.table-prefix must contain 1-32 letters, numbers, or underscores");
        }
        if (mariadb.connectionTimeoutMillis < 250
                || mariadb.validationTimeoutMillis < 250
                || mariadb.connectTimeoutMillis < 100
                || mariadb.socketTimeoutMillis < 100) {
            throw new IllegalArgumentException("MariaDB timeouts are too short");
        }
        if (mariadb.validationTimeoutMillis > mariadb.connectionTimeoutMillis) {
            throw new IllegalArgumentException(
                    "mariadb.validation-timeout-millis cannot exceed connection-timeout-millis");
        }
        if (mariadb.idleTimeoutMillis < 10_000 || mariadb.maxLifetimeMillis < 30_000) {
            throw new IllegalArgumentException(
                    "MariaDB idle timeout must be at least 10000ms and max lifetime at least 30000ms");
        }
        if (mariadb.maximumPoolSize < 1 || mariadb.maximumPoolSize > 64
                || mariadb.minimumIdle < 0 || mariadb.minimumIdle > mariadb.maximumPoolSize) {
            throw new IllegalArgumentException("Invalid MariaDB connection pool sizes");
        }
        if (mariadb.workerThreads < 1 || mariadb.workerThreads > 64) {
            throw new IllegalArgumentException("mariadb.worker-threads must be between 1 and 64");
        }
        if (mariadb.maxQueuedOperations < 1 || mariadb.maxQueuedOperations > 100_000) {
            throw new IllegalArgumentException(
                    "mariadb.max-queued-operations must be between 1 and 100000");
        }
        if (chat.maxPendingMessagesPerSender < 1 || chat.maxPendingMessagesPerSender > 100) {
            throw new IllegalArgumentException(
                    "chat.max-pending-messages-per-sender must be between 1 and 100");
        }
        if (chat.clearLines < 1 || chat.clearLines > 200) {
            throw new IllegalArgumentException("chat.clear-lines must be between 1 and 200");
        }
        if (chat.maxMessageAgeMillis < 100 || chat.maxMessageAgeMillis > 60_000) {
            throw new IllegalArgumentException(
                    "chat.max-message-age-millis must be between 100 and 60000");
        }
        if (chat.maxDeliveryAgeMillis < 1_000 || chat.maxDeliveryAgeMillis > 300_000) {
            throw new IllegalArgumentException(
                    "chat.max-delivery-age-millis must be between 1000 and 300000");
        }
        if (mentions.prefix == null || mentions.prefix.isBlank()) {
            throw new IllegalArgumentException("mentions.prefix cannot be blank");
        }
        if (mentions.soundVolume < 0 || mentions.soundPitch < 0 || mentions.soundPitch > 2) {
            throw new IllegalArgumentException("Invalid mention sound volume or pitch");
        }
        if (itemLinks.placeholders == null || itemLinks.placeholders.isEmpty()
                || itemLinks.placeholders.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException("item-links.placeholders must contain at least one value");
        }
        if (itemLinks.responseTimeoutMillis < 100 || itemLinks.responseTimeoutMillis > 10_000) {
            throw new IllegalArgumentException("item-links.response-timeout-millis must be between 100 and 10000");
        }
        if (coordinates == null || coordinates.placeholders == null
                || coordinates.placeholders.isEmpty()
                || coordinates.placeholders.stream()
                .anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException(
                    "coordinates.placeholders must contain at least one value");
        }
        if (coordinates.format == null || coordinates.format.isBlank()) {
            throw new IllegalArgumentException("coordinates.format cannot be blank");
        }
        if (coordinates.responseTimeoutMillis < 100
                || coordinates.responseTimeoutMillis > 10_000) {
            throw new IllegalArgumentException(
                    "coordinates.response-timeout-millis must be between 100 and 10000");
        }
        if (externalPlaceholders == null || externalPlaceholders.responseTimeoutMillis < 100
                || externalPlaceholders.responseTimeoutMillis > 10_000) {
            throw new IllegalArgumentException(
                    "external-placeholders.response-timeout-millis must be between 100 and 10000");
        }
        if (formats.responsePrefix == null) {
            throw new IllegalArgumentException("messages.yml response-prefix cannot be null");
        }
        if (formats.me == null) {
            throw new IllegalArgumentException("formats.me cannot be null");
        }
        if (notifications == null) {
            throw new IllegalArgumentException("notifications cannot be null");
        }
        if (formats.join == null || formats.leave == null || formats.serverSwitch == null
                || formats.globalJoin == null || formats.globalLeave == null) {
            throw new IllegalArgumentException("lifecycle formats cannot be null");
        }
        if (formats.join.isBlank() || formats.leave.isBlank() || formats.serverSwitch.isBlank()
                || formats.globalJoin.isBlank() || formats.globalLeave.isBlank()) {
            throw new IllegalArgumentException(
                    "lifecycle formats cannot be blank; use notification toggles or permissions to control them");
        }
    }

    public ChatPolicy policy() {
        return new ChatPolicy(chat.maxMessageLength, chat.rateLimitMessages,
                Duration.ofMillis(chat.rateLimitWindowMillis));
    }

    public List<ChannelDefinition> channelDefinitions() {
        return channels.stream().map(channel -> new ChannelDefinition(
                channel.id,
                channel.displayName,
                ChannelScope.valueOf(channel.scope.toUpperCase()),
                Permissions.channelSend(channel.id),
                Permissions.channelReceive(channel.id),
                Permissions.BYPASS_CHANNEL_RESTRICTIONS,
                channel.aliases,
                channel.format
        )).toList();
    }

    public static final class Chat {
        public boolean suppressUnsecuredChatWarning;
        public int clearLines = 50;
        public int maxMessageLength = 256;
        public int rateLimitMessages = 5;
        public long rateLimitWindowMillis = 5_000;
        public int maxPendingMessagesPerSender = 8;
        public long maxMessageAgeMillis = 5_000;
        public long maxDeliveryAgeMillis = 30_000;
    }

    public static final class ExternalPlaceholders {
        public boolean enabled = true;
        public long responseTimeoutMillis = 350;
    }

    public static final class Notifications {
        public boolean localJoin = true;
        public boolean localLeave = true;
        public boolean globalJoin = false;
        public boolean globalLeave = false;
    }

    public static final class Mentions {
        public boolean enabled = true;
        public String prefix = "@";
        public String highlightFormat = "<color:#e5c890><bold><mention></bold></color>";
        public boolean playSound = true;
        public String sound = "minecraft:entity.experience_orb.pickup";
        public float soundVolume = 1.0f;
        public float soundPitch = 1.0f;
    }

    public static final class ItemLinks {
        public boolean enabled = true;
        public List<String> placeholders = new ArrayList<>(List.of("<item>", "[item]"));
        public String format = "<color:#8caaee>[<amount>x <item_name>]</color>";
        public long responseTimeoutMillis = 1_500;
    }

    public static final class Coordinates {
        public boolean enabled = true;
        public List<String> placeholders = new ArrayList<>(List.of("<coords>", "[coords]"));
        public String format = "<color:#8caaee>[<x>, <y>, <z>]</color>";
        public long responseTimeoutMillis = 1_500;
    }

    public static final class MariaDb {
        public boolean enabled;
        public boolean fallbackToMemory = false;
        public String jdbcUrl = "jdbc:mariadb://127.0.0.1:3306/moonbase";
        public String username = "moonbase";
        public String password = "";
        public String tablePrefix = "moonbase";
        public int maximumPoolSize = 8;
        public int minimumIdle = 2;
        public long connectionTimeoutMillis = 10_000;
        public long validationTimeoutMillis = 5_000;
        public long idleTimeoutMillis = 600_000;
        public long maxLifetimeMillis = 1_800_000;
        public long connectTimeoutMillis = 10_000;
        public long socketTimeoutMillis = 15_000;
        public int workerThreads = 8;
        public int maxQueuedOperations = 1_024;
    }

    public static final class RabbitMq {
        public boolean enabled = false;
        public boolean fallbackToLocal = true;
        public String uri = "amqp://guest:guest@127.0.0.1:5672/%2f";
        public String exchange = "moonbase.events";
        public String queuePrefix = "moonbase.velocity";
        public long publishConfirmTimeoutMillis = 5_000;
    }

    public static final class LibertyBans {
        public boolean failClosed = true;
    }

    public static final class Formats {
        @JsonIgnore
        private Map<String, String> discordByChannel = Map.of();

        public String discordFormat(String channelId) {
            return discordByChannel.get(channelId);
        }

        public String chatClear = "<gray><target> chat was cleared by <prefix><name><suffix>.</gray>";
        /** Read from {@code response-prefix} at the top of {@code messages.yml}. */
        @JsonIgnore
        public String responsePrefix = "<color:#9333ea><bold>Moonbase</bold></color> "
                + "<color:#767676><bold>»</bold></color> ";
        public String me = "<color:#767676>* </color><prefix><name><suffix> <message>";
        public String directIncoming = "<color:#6197fa>[<color:#cccccc>You</color> "
                + "<bold>←</bold></color> <color:#cccccc><name></color>"
                + "<color:#6197fa>]</color> <color:#767676><bold>»</bold></color> <message>";
        public String directOutgoing = "<color:#6197fa>[<color:#cccccc>You</color> "
                + "<bold>→</bold></color> <color:#cccccc><target></color>"
                + "<color:#6197fa>]</color> <color:#767676><bold>»</bold></color> <message>";
        public String group = "<color:#767676>[</color><color:#eebebe><target></color>"
                + "<color:#767676>]</color> <prefix><name><suffix> "
                + "<color:#767676><bold>»</bold></color> <message>";
        public String broadcast = "<color:#767676>[</color><color:#ef9f76>"
                + "<bold>Broadcast</bold></color><color:#767676>]</color> <message>";
        public String socialSpy = "<color:#767676><bold>SS</bold> [<target> @ <server>]</color> "
                + "<prefix><name><suffix> <color:#767676><bold>»</bold></color> <message>";
        public String socialSpyDirect = "<color:#767676><bold>SS</bold> [<color:#cccccc><name></color> "
                + "<bold>→</bold> <color:#cccccc><target></color>]</color> "
                + "<color:#767676><bold>»</bold></color> <message>";
        public String globalJoin = "<yellow><name> joined <server></yellow>";
        public String globalLeave = "<yellow><name> left <server></yellow>";
        public String join = "<yellow><name> joined the game</yellow>";
        public String leave = "<yellow><name> left the game</yellow>";
        public String serverSwitch = "<yellow><user> left <old_server> and joined <new_server>.</yellow>";
    }

    public static final class Channel {
        public String id;
        public List<String> aliases = new ArrayList<>();
        public String displayName;
        public String scope;
        public String format;
        public String discordFormat;
        public String discordUsernameFormat;
        public String discordMessageFormat;

        static String defaultDiscordFormat(String id) {
            String marker = switch (id.toLowerCase(Locale.ROOT)) {
                case "global" -> "<green><bold>G</bold></green> ";
                case "local" -> "";
                default -> "<channel> ";
            };
            return "<color:#5865f2>[Discord]</color> " + marker
                    + "<name> <color:#767676><bold>»</bold></color> <message>";
        }

        private String checkedDiscordFormat() {
            if (discordFormat == null || discordFormat.isBlank()) {
                throw new IllegalArgumentException("Channel " + id + " requires a nonblank discord-format");
            }
            return discordFormat;
        }
    }
}
