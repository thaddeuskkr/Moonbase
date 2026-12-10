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
    public Utilities utilities = new Utilities();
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

    public static final class BackendLink {
        public boolean enabled;
        public String bindHost = "127.0.0.1";
        public int port = 25765;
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
        public List<String> itemBlacklist = new ArrayList<>();
        public boolean repairEnchanted = DEFAULTS.repairEnchanted();
        public List<String> motd = new ArrayList<>(DEFAULTS.motd());
        public List<String> rules = new ArrayList<>(DEFAULTS.rules());
        public boolean motdOnJoin = DEFAULTS.motdOnJoin();
        @JsonIgnore
        private UtilitySettings settings = DEFAULTS;

        public static final class Teleport {
            public int requestTimeoutSeconds = DEFAULTS.teleport().requestTimeoutSeconds();
            public int delaySeconds = DEFAULTS.teleport().delaySeconds();
            public boolean cancelOnMove = DEFAULTS.teleport().cancelOnMove();
            public int cooldownSeconds = DEFAULTS.teleport().cooldownSeconds();
            public boolean backOnDeath = DEFAULTS.teleport().backOnDeath();
        }

        public static final class Homes {
            public int defaultLimit = DEFAULTS.homes().defaultLimit();
            public Map<String, Integer> limits = new LinkedHashMap<>();
            public boolean bedOrSpawnFallback = DEFAULTS.homes().bedOrSpawnFallback();
        }

        public static final class Warps {
            public boolean perWarpPermissions = DEFAULTS.perWarpPermissions();
        }

        /** The validated utility settings that Velocity applies and sends to linked backends. */
        public UtilitySettings settings() {
            return settings;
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
            if (disabledCommands == null || teleport == null || homes == null || homes.limits == null || warps == null
                    || itemBlacklist == null || motd == null || rules == null) {
                throw new IllegalArgumentException("utilities settings cannot be empty; remove a key to use its default");
            }
            try {
                settings = new UtilitySettings(new java.util.HashSet<>(disabledCommands),
                        new UtilitySettings.Teleport(teleport.requestTimeoutSeconds, teleport.delaySeconds,
                                teleport.cancelOnMove, teleport.cooldownSeconds, teleport.backOnDeath),
                        new UtilitySettings.Homes(homes.defaultLimit, homes.limits, homes.bedOrSpawnFallback),
                        warps.perWarpPermissions, nearRadius, maxWalkSpeed, maxFlySpeed, maxItemAmount,
                        new java.util.HashSet<>(itemBlacklist), repairEnchanted, motd, rules, motdOnJoin);
            } catch (IllegalArgumentException | NullPointerException invalid) {
                throw new IllegalArgumentException("utilities." + invalid.getMessage(), invalid);
            }
        }
    }

    public void validate() {
        if (backendLink.bindHost == null || backendLink.bindHost.isBlank()
                || backendLink.port < 1 || backendLink.port > 65535) {
            throw new IllegalArgumentException("Invalid backend-link bind address");
        }
        if (utilities == null) {
            throw new IllegalArgumentException("utilities cannot be empty");
        }
        utilities.validate();
        if (instanceId == null || instanceId.isBlank()) {
            throw new IllegalArgumentException("instance-id cannot be blank");
        }
        if (channels.isEmpty()) {
            throw new IllegalArgumentException("At least one channel must be configured");
        }
        ChannelRegistry registry = new ChannelRegistry(channelDefinitions());
        ChannelDefinition configuredDefault = registry.find(defaultChannel)
                .orElseThrow(() -> new IllegalArgumentException(
                        "default-channel must name a configured channel or alias"));
        defaultChannel = configuredDefault.id();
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
            throw new IllegalArgumentException("formats.response-prefix cannot be null");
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
        public String chatClear = "<gray><target> chat was cleared by <prefix><name><suffix>.</gray>";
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
                + "<prefix><name><suffix><color:#767676><bold>»</bold></color> <message>";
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
    }
}
