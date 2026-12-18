package dev.tkkr.moonbase.velocity.config;

import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.velocity.discord.DiscordCommand;

import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class DiscordSettings {
    private static final Pattern WEBHOOK = Pattern.compile(
            "https://(?:(?:canary|ptb)\\.)?discord(?:app)?\\.com/api/(?:v10/)?webhooks/([0-9]+)/[A-Za-z0-9._-]+");

    public boolean webhookEnabled;
    public Set<String> chatAllowedMentions = Set.of("users");
    public String presenceUsernameFormat = "Moonbase";
    public String joinMessageFormat = "🟢 **<name>** joined <server>";
    public String leaveMessageFormat = "🔴 **<name>** left <server>";
    public String deathUsernameFormat = "Moonbase";
    public String deathMessageFormat = "💀 <message>";
    public String advancementMessageFormat = "🏆 <message>";
    public String onlineMessageFormat = "🟢 **<server>** is online";
    public String offlineMessageFormat = "🔴 **<server>** is unreachable";
    public String broadcastUsernameFormat = "Broadcast";
    public String broadcastMessageFormat = "<message>";
    public String serverBroadcastUsernameFormat = "Broadcast";
    public String serverBroadcastMessageFormat = "**[<target_server>]** <message>";
    public boolean botEnabled;
    public String botToken = "";
    public Map<String, Set<String>> commandRoles = Map.of();
    public String avatarUrl = "https://mc-heads.net/avatar/{uuid}/128";
    public String fallbackAvatarUrl = "https://mc-heads.net/avatar/Steve/128";
    public Map<String, Route> routes = new LinkedHashMap<>();

    public static final class Route {
        public List<String> servers = List.of();
        public boolean joins;
        public boolean leaves;
        public boolean deaths = true;
        public boolean advancements;
        public boolean lifecycle;
        public String statusChannel;
        public boolean broadcasts;
        public boolean serverBroadcasts;
        public String webhookUrl;
        public String webhookEnv;
        public List<String> channels = List.of("global", "local");
        public Set<String> commandChannels = Set.of();
        public Map<String, String> talkback = Map.of();
    }

    public record Talkback(Set<String> servers, String channel) {
        public boolean includes(String server) {
            return servers.contains(server.toLowerCase(Locale.ROOT));
        }
    }

    public record Outbound(Set<String> servers, Set<String> channels, URI endpoint,
                           boolean broadcasts, boolean serverBroadcasts, boolean joins, boolean leaves, boolean deaths,
                           boolean advancements, boolean lifecycle) {
        public boolean forwards(String server, String channel) {
            return servers.contains(server.toLowerCase(Locale.ROOT)) && channels.contains(channel);
        }

        @Override
        public String toString() {
            return "Outbound[servers=" + servers + ", channels=" + channels + "]";
        }
    }

    public record WebhookFormat(String username, String message) {}

    private Map<String, WebhookFormat> webhookFormats = Map.of();

    void setWebhookFormats(List<AppConfig.Channel> channels) {
        webhookFormats = channels.stream().collect(Collectors.toUnmodifiableMap(
                channel -> channel.id.toLowerCase(Locale.ROOT), channel -> {
                    if (channel.discordUsernameFormat == null || channel.discordUsernameFormat.isBlank()) {
                        throw new IllegalArgumentException("Channel " + channel.id + " requires a nonblank discord-username-format");
                    }
                    if (channel.discordMessageFormat == null || channel.discordMessageFormat.isBlank()) {
                        throw new IllegalArgumentException("Channel " + channel.id + " requires a nonblank discord-message-format");
                    }
                    return new WebhookFormat(channel.discordUsernameFormat, channel.discordMessageFormat);
                }));
    }

    public WebhookFormat webhookFormat(String channelId) {
        return webhookFormats.get(channelId);
    }

    private Map<String, Set<String>> commandBackends = Map.of();
    private Map<String, Set<String>> statusChannels = Map.of();
    private Map<String, Outbound> webhooks = Map.of();
    private Map<String, Talkback> inbound = Map.of();
    private String token;

    public Map<String, Set<String>> commandBackends() {
        return commandBackends;
    }

    public Map<String, Set<String>> statusChannels() {
        return statusChannels;
    }

    public boolean relayAdvancements(String server) {
        String key = server.toLowerCase(Locale.ROOT);
        return webhooks.values().stream().anyMatch(route -> route.advancements() && route.servers().contains(key));
    }

    public boolean relayDeaths(String server) {
        String key = server.toLowerCase(Locale.ROOT);
        return webhooks.values().stream().anyMatch(route -> route.deaths() && route.servers().contains(key));
    }

    public Map<String, Outbound> webhooks() {
        return webhooks;
    }

    public Map<String, Talkback> talkback() {
        return inbound;
    }

    public String token() {
        return token;
    }

    public void validate(ChannelRegistry registry, Function<String, String> environment) {
        token = null;
        statusChannels = Map.of();
        commandBackends = Map.of();
        webhooks = Map.of();
        inbound = Map.of();
        if (chatAllowedMentions == null || chatAllowedMentions.stream().anyMatch(value -> value == null)
                || !Set.of("users", "roles", "everyone").containsAll(chatAllowedMentions)) {
            throw new IllegalArgumentException("discord.chat-allowed-mentions accepts only users, roles and everyone");
        }
        if (commandRoles == null) {
            throw new IllegalArgumentException("discord.command-roles must map command names to role IDs");
        }
        commandRoles.forEach((name, roles) -> {
            if (DiscordCommand.find(name) == null) {
                throw new IllegalArgumentException("Unknown Discord command in discord.command-roles: " + name);
            }
            String where = "discord.command-roles." + name;
            if (roles == null || roles.isEmpty()) {
                throw new IllegalArgumentException(where + " must list at least one role ID");
            }
            roles.forEach(id -> checkId(id, where));
        });
        if (!webhookEnabled && !botEnabled) {
            return;
        }
        if (routes == null || routes.isEmpty()) {
            throw new IllegalArgumentException("discord.routes must contain at least one route");
        }
        if (webhookEnabled && (presenceUsernameFormat == null || presenceUsernameFormat.isBlank()
                || joinMessageFormat == null || joinMessageFormat.isBlank()
                || leaveMessageFormat == null || leaveMessageFormat.isBlank())) {
            throw new IllegalArgumentException("Discord presence formats cannot be blank");
        }
        if (webhookEnabled && (deathUsernameFormat == null || deathUsernameFormat.isBlank()
                || deathMessageFormat == null || deathMessageFormat.isBlank())) {
            throw new IllegalArgumentException("Discord death formats cannot be blank");
        }
        if (webhookEnabled && (broadcastUsernameFormat == null || broadcastUsernameFormat.isBlank()
                || broadcastMessageFormat == null || broadcastMessageFormat.isBlank()
                || serverBroadcastUsernameFormat == null || serverBroadcastUsernameFormat.isBlank()
                || serverBroadcastMessageFormat == null || serverBroadcastMessageFormat.isBlank())) {
            throw new IllegalArgumentException("Discord broadcast formats cannot be blank");
        }
        if (webhookEnabled && (avatarUrl == null || !avatarUrl.contains("{uuid}")
                || !https(avatarUrl.replace("{uuid}", "uuid")) || !https(fallbackAvatarUrl))) {
            throw new IllegalArgumentException("Discord avatars require HTTPS URLs and avatar-url must contain {uuid}");
        }
        if (botEnabled) {
            token = botToken == null || botToken.isBlank() ? environment.apply("MOONBASE_DISCORD_BOT_TOKEN") : botToken.strip();
            if (token == null || token.isBlank()) {
                throw new IllegalArgumentException("Set discord.bot-token or MOONBASE_DISCORD_BOT_TOKEN");
            }
        }
        if (webhookEnabled && (advancementMessageFormat == null || advancementMessageFormat.isBlank()
                || onlineMessageFormat == null || onlineMessageFormat.isBlank()
                || offlineMessageFormat == null || offlineMessageFormat.isBlank())) {
            throw new IllegalArgumentException("Discord advancement and lifecycle formats cannot be blank");
        }
        var boards = new HashMap<String, Set<String>>();
        var commands = new HashMap<String, Set<String>>();
        var outgoing = new LinkedHashMap<String, Outbound>();
        var incoming = new HashMap<String, Talkback>();
        var webhookIds = new HashSet<String>();
        for (var entry : routes.entrySet()) {
            String key = entry.getKey();
            String where = "discord.routes." + key;
            Route route = entry.getValue();
            if (key.isBlank() || route == null || route.servers == null || route.servers.isEmpty()
                    || route.servers.stream().anyMatch(s -> s == null || s.isBlank())) {
                throw new IllegalArgumentException(where + ".servers must list at least one backend");
            }
            Set<String> group = route.servers.stream().map(s -> s.strip().toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
            if (webhookEnabled && (route.webhookUrl != null || route.webhookEnv != null)) {
                outgoing.put(key, outbound(route, group, where, registry, environment, webhookIds));
            }
            if (botEnabled) {
                if (route.statusChannel != null) {
                    checkId(route.statusChannel, where + ".status-channel");
                    if (boards.putIfAbsent(route.statusChannel, group) != null) {
                        throw new IllegalArgumentException("Duplicate Discord status channel " + route.statusChannel);
                    }
                }
                if (route.commandChannels == null) {
                    throw new IllegalArgumentException(where + ".command-channels must list Discord channel IDs");
                }
                for (String id : route.commandChannels) {
                    checkId(id, where + ".command-channels");
                    commands.computeIfAbsent(id, ignored -> new HashSet<>()).addAll(group);
                }
                if (route.talkback == null) {
                    throw new IllegalArgumentException(where + ".talkback must map Discord channel IDs to Minecraft channels");
                }
                route.talkback.forEach((id, channel) -> {
                    checkId(id, where + ".talkback");
                    commands.computeIfAbsent(id, ignored -> new HashSet<>()).addAll(group);
                    String target = channelId(registry, channel, where + ".talkback");
                    if (incoming.putIfAbsent(id, new Talkback(group, target)) != null) {
                        throw new IllegalArgumentException("Duplicate Discord talkback channel " + id);
                    }
                });
            }
        }
        if (webhookEnabled && outgoing.isEmpty()) {
            throw new IllegalArgumentException("Set webhook-url or webhook-env on at least one Discord route or disable webhooks");
        }
        commands.replaceAll((id, servers) -> Set.copyOf(servers));
        statusChannels = Map.copyOf(boards);
        commandBackends = Map.copyOf(commands);
        webhooks = Map.copyOf(outgoing);
        inbound = Map.copyOf(incoming);
    }

    private static Outbound outbound(Route route, Set<String> group, String where, ChannelRegistry registry,
                                     Function<String, String> environment, Set<String> webhookIds) {
        if (route.channels == null || (route.channels.isEmpty() && !route.broadcasts && !route.serverBroadcasts
                && !route.joins && !route.leaves && !route.deaths && !route.lifecycle && !route.advancements)) {
            throw new IllegalArgumentException(where + " needs chat channels, broadcasts, presence, lifecycle, advancement or death notifications");
        }
        var ids = route.channels.stream().map(name -> channelId(registry, name, where + ".channels"))
                .collect(Collectors.toUnmodifiableSet());
        String url = route.webhookUrl;
        if (route.webhookEnv != null) {
            if (url != null) {
                throw new IllegalArgumentException(where + " must specify only one of webhook-url and webhook-env");
            }
            if (!route.webhookEnv.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                throw new IllegalArgumentException(where + ".webhook-env must be an environment variable name");
            }
            url = environment.apply(route.webhookEnv);
        }
        var match = WEBHOOK.matcher(url == null ? "" : url);
        if (!match.matches()) {
            String source = route.webhookEnv == null ? where + ".webhook-url" : route.webhookEnv;
            throw new IllegalArgumentException("Set " + source + " to the copied Discord webhook URL");
        }
        if (!webhookIds.add(match.group(1))) {
            throw new IllegalArgumentException(where + " repeats a Discord webhook. Combine its servers in one route.");
        }
        return new Outbound(group, ids, URI.create(url + "?wait=true"), route.broadcasts, route.serverBroadcasts,
                route.joins, route.leaves, route.deaths, route.advancements, route.lifecycle);
    }

    private static String channelId(ChannelRegistry registry, String name, String where) {
        return registry.find(name).orElseThrow(() ->
                new IllegalArgumentException("Unknown Minecraft channel in " + where + ": " + name)).id();
    }

    private static void checkId(String id, String where) {
        if (id == null || !id.matches("[1-9][0-9]{16,19}")) {
            throw new IllegalArgumentException(where + " requires a Discord ID");
        }
        Long.parseUnsignedLong(id);
    }

    private static boolean https(String value) {
        if (value == null) {
            return false;
        }
        URI uri = URI.create(value);
        return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
    }
}
