package dev.tkkr.moonbase.velocity.discord;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.MessageTransport;
import dev.tkkr.moonbase.core.service.RequestAudience;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.velocity.service.NetworkMessageService;
import dev.tkkr.moonbase.link.BackendSettings;
import dev.tkkr.moonbase.velocity.link.ConfigAuthority;
import dev.tkkr.moonbase.velocity.config.ConfigLoader;
import dev.tkkr.moonbase.velocity.config.DiscordSettings;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.channel.concrete.PrivateChannel;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.interactions.commands.SlashCommandInteraction;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.MessageType;
import net.dv8tion.jda.api.entities.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class DiscordIntegrationTest {
    @TempDir java.nio.file.Path directory;

    private static DiscordCommand.Context context(ProxyServer proxy) {
        return new DiscordCommand.Context(proxy, p -> false, null, null, null, null, null, () -> null);
    }

    private DiscordSettings settings() throws Exception {
        var config = new ConfigLoader().load(directory);
        var settings = config.discord;
        assertFalse(settings.botEnabled);
        assertFalse(settings.webhookEnabled);
        settings.webhookEnabled = true;
        var route = new DiscordSettings.Route();
        route.servers = List.of("Lobby", "empty");
        settings.routes.put("default", route);
        var channels = new ChannelRegistry(config.channelDefinitions());
        assertThrows(IllegalArgumentException.class, () -> settings.validate(channels, key -> null));
        route.webhookUrl = "https://example.com/secret";
        var error = assertThrows(IllegalArgumentException.class, () -> settings.validate(channels, key -> null));
        assertFalse(error.getMessage().contains("secret"));
        route.webhookUrl = "https://discord.com/api/webhooks/12345/fake";
        route.webhookEnv = "HOOK";
        assertThrows(IllegalArgumentException.class, () -> settings.validate(channels, key -> null));
        route.webhookEnv = null;
        settings.validate(channels, key -> fail("Direct URLs must not read the environment"));
        assertTrue(settings.webhooks().get("default").forwards("LOBBY", "local"));
        assertFalse(settings.webhooks().get("default").forwards("lobby", "staff"));
        return settings;
    }

    @Test
    void inlineBotTokenTakesPriorityAndBlankUsesEnvironment() throws Exception {
        var file = directory.resolve("config.yml");
        var yaml = """
                discord:
                  bot-enabled: true
                  bot-token: '  inline-test-token  '
                  routes:
                    smp:
                      servers: [lobby]
                """;
        java.nio.file.Files.writeString(file, yaml);
        var loader = new ConfigLoader();
        var config = loader.load(directory);
        var channels = new ChannelRegistry(config.channelDefinitions());
        var settings = config.discord;
        assertEquals("inline-test-token", settings.token());
        settings.validate(channels, key -> fail("Inline token must not read the environment"));

        java.nio.file.Files.writeString(file, yaml.replace("inline-test-token", "replacement"));
        assertEquals("replacement", loader.load(directory).discord.token());
        settings.botToken = " ";
        settings.validate(channels, Map.of("MOONBASE_DISCORD_BOT_TOKEN", "from-env")::get);
        assertEquals("from-env", settings.token());
        assertThrows(IllegalArgumentException.class, () -> settings.validate(channels, key -> null));
    }

    private DiscordSettings routed(boolean bot) throws Exception {
        java.nio.file.Files.writeString(directory.resolve("config.yml"), """
                discord:
                  routes:
                    smp:
                      servers: [survival, lobby]
                      webhook-url: 'https://discord.com/api/webhooks/12345/fake'
                      channels: [g, local]
                      talkback:
                        '223456789012345678': g
                        '323456789012345678': local
                    creative:
                      servers: [build]
                      webhook-env: BUILD_HOOK
                      channels: [global]
                      talkback:
                        '423456789012345678': l
                """);
        var config = new ConfigLoader().load(directory);
        var settings = config.discord;
        settings.botEnabled = bot;
        settings.webhookEnabled = true;
        settings.validate(new ChannelRegistry(config.channelDefinitions()), Map.of(
                "MOONBASE_DISCORD_BOT_TOKEN", "fake",
                "BUILD_HOOK", "https://discord.com/api/webhooks/67890/fake")::get);
        return settings;
    }

    @Test
    void resolvesChannelAliasesAndRejectsAmbiguousTalkback() throws Exception {
        var config = routed(true);
        var inbound = config.talkback();
        assertEquals("global", inbound.get("223456789012345678").channel());
        assertEquals("local", inbound.get("323456789012345678").channel());
        assertTrue(inbound.get("423456789012345678").includes("build"));
        assertFalse(inbound.get("423456789012345678").includes("lobby"));
        assertFalse(config.webhooks().get("creative").forwards("build", "local"));
        assertTrue(config.webhooks().get("smp").forwards("survival", "global"));
        var channels = new ChannelRegistry(new ConfigLoader().load(directory).channelDefinitions());
        assertThrows(IllegalArgumentException.class, () -> config.validate(channels,
                key -> "https://discord.com/api/webhooks/12345/fake"));
        config.webhookEnabled = false;
        config.routes.get("creative").talkback = Map.of("223456789012345678", "local");
        assertThrows(IllegalArgumentException.class, () -> config.validate(channels, key -> "fake"));
        config.routes.get("creative").talkback = Map.of("423456789012345678", "missing");
        assertThrows(IllegalArgumentException.class, () -> config.validate(channels, key -> "fake"));
    }

    @Test
    void separateWebhooksOnlyReceiveTheirBackendsAndStopOnReload() throws Exception {
        var config = routed(false);
        var posts = new LinkedBlockingQueue<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                String text = new ObjectMapper().readTree(exchange.getRequestBody()).get("content").asText();
                posts.add(exchange.getRequestURI().getPath() + "/" + text);
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        try (var bridge = new DiscordIntegration(null, null, player -> false, LoggerFactory.getLogger(getClass()))) {
            bridge.configure(config, (name, endpoint) -> URI.create("http://127.0.0.1:" + server.getAddress().getPort()
                    + endpoint.getPath()));
            var publish = bridge.observer(stub(Player.class, Map.of("isActive", true, "isOnlineMode", true)));
            for (String backend : List.of("staff", "survival", "lobby", "build")) {
                publish.accept(chat(UUID.randomUUID(), RouteKind.CHANNEL, backend, backend));
            }
            var expected = new java.util.HashSet<>(Set.of("/api/webhooks/12345/fake/survival",
                    "/api/webhooks/12345/fake/lobby", "/api/webhooks/67890/fake/build"));
            while (!expected.isEmpty()) {
                assertTrue(expected.remove(posts.poll(5, TimeUnit.SECONDS)));
            }
            bridge.configure(new DiscordSettings());
            publish.accept(chat(UUID.randomUUID(), RouteKind.CHANNEL, "lobby", "stale"));
            assertNull(posts.poll(250, TimeUnit.MILLISECONDS));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void deathNoticesDefaultOnRespectRouteOptOutAndCannotPing() throws Exception {
        java.nio.file.Files.writeString(directory.resolve("config.yml"), """
                discord:
                  webhook-enabled: true
                  death-username-format: 'Deaths | <server>'
                  death-message-format: '💀 <message> (<name>)'
                  routes:
                    smp:
                      servers: [lobby, survival]
                      channels: []
                      advancements: true
                      webhook-url: 'https://discord.com/api/webhooks/12345/fake'
                    quiet:
                      servers: [lobby, build]
                      deaths: false
                      webhook-url: 'https://discord.com/api/webhooks/98765/fake'
                """);
        var config = new ConfigLoader().load(directory);
        assertTrue(BackendSettings.decode(ConfigAuthority.encode(config, "Lobby")).relayDeaths());
        assertFalse(BackendSettings.decode(ConfigAuthority.encode(config, "build")).relayDeaths());
        var posts = new LinkedBlockingQueue<JsonNode>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                posts.add(new ObjectMapper().readTree(exchange.getRequestBody()));
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        var hidden = new AtomicBoolean(true);
        var player = stub(Player.class, Map.of("isActive", true, "getUsername", "Alex"));
        var lobby = stub(ServerConnection.class, Map.of("getPlayer", player,
                "getServerInfo", new ServerInfo("Lobby", new InetSocketAddress(25565))));
        var build = stub(ServerConnection.class, Map.of("getPlayer", player,
                "getServerInfo", new ServerInfo("build", new InetSocketAddress(25566))));
        try (var bridge = new DiscordIntegration(null, null, p -> hidden.get(), LoggerFactory.getLogger(getClass()))) {
            bridge.configure(config.discord, (name, endpoint) ->
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
            assertTrue(config.discord.relayAdvancements("LOBBY"));
            assertFalse(config.discord.relayAdvancements("build"));
            bridge.advancement(lobby, "hidden");
            bridge.death(lobby, "hidden");
            hidden.set(false);
            bridge.advancement(build, "wrong backend");
            bridge.advancement(lobby, "Alex accomplished @everyone");
            var advancement = posts.poll(5, TimeUnit.SECONDS);
            assertNotNull(advancement);
            assertEquals("🏆 Alex accomplished @everyone", advancement.get("content").asText());
            assertEquals("[]", advancement.at("/allowed_mentions/parse").toString());
            bridge.death(build, "wrong backend");
            bridge.death(lobby, " ");
            bridge.death(lobby, "Alex was slain using @everyone <name>");
            var post = posts.poll(5, TimeUnit.SECONDS);
            assertNotNull(post);
            assertEquals("Deaths | Lobby", post.get("username").asText());
            assertEquals("💀 Alex was slain using @everyone <name> (Alex)", post.get("content").asText());
            assertEquals("[]", post.at("/allowed_mentions/parse").toString());
            assertFalse(post.has("avatar_url"));
            assertNull(posts.poll(250, TimeUnit.MILLISECONDS));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void presenceFollowsRouteBoundariesOnceAndAllowsNotificationOnlyWebhooks() throws Exception {
        java.nio.file.Files.writeString(directory.resolve("config.yml"), """
                discord:
                  webhook-enabled: true
                  routes:
                    smp:
                      servers: [lobby, survival]
                      channels: []
                      joins: true
                      leaves: true
                      webhook-url: 'https://discord.com/api/webhooks/12345/fake'
                    welcome:
                      servers: [build]
                      joins: true
                      webhook-url: 'https://discord.com/api/webhooks/67890/fake'
                    quiet:
                      servers: [build, lobby]
                      webhook-url: 'https://discord.com/api/webhooks/98765/fake'
                """);
        var config = new ConfigLoader().load(directory).discord;
        var posts = new LinkedBlockingQueue<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                var post = new ObjectMapper().readTree(exchange.getRequestBody());
                posts.add(exchange.getRequestURI().getPath() + "/" + post.path("username").asText()
                        + "/" + post.path("content").asText());
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        try (var bridge = new DiscordIntegration(null, null, player -> false, LoggerFactory.getLogger(getClass()))) {
            bridge.configure(config, (name, endpoint) ->
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/" + name));
            var transport = stub(MessageTransport.class, Map.of("publish",
                    java.util.concurrent.CompletableFuture.completedFuture(null)));
            var messages = new NetworkMessageService(transport, null, null, null, null);
            messages.onPresence(bridge::presence);
            var player = stub(Player.class, Map.of("getUsername", "Alex", "getUniqueId", UUID.randomUUID()));
            messages.playerJoined(player, "Lobby");
            messages.playerSwitchedServers(player, "Lobby", "survival");
            messages.playerSwitchedServers(player, "survival", "build");
            messages.playerLeft(player, "build");
            var expected = new java.util.HashSet<>(Set.of("/smp/Moonbase/🟢 **Alex** joined Lobby",
                    "/smp/Moonbase/🔴 **Alex** left survival", "/welcome/Moonbase/🟢 **Alex** joined build"));
            while (!expected.isEmpty()) {
                assertTrue(expected.remove(posts.poll(5, TimeUnit.SECONDS)));
            }
            assertNull(posts.poll(250, TimeUnit.MILLISECONDS));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void broadcastsRespectRouteOptInsAndOnlyShowMatchingTargetsOnce() throws Exception {
        java.nio.file.Files.writeString(directory.resolve("config.yml"), """
                discord:
                  webhook-enabled: true
                  broadcast-username-format: 'Network'
                  server-broadcast-username-format: 'News from <target_server>'
                  routes:
                    smp:
                      servers: [survival, lobby]
                      channels: []
                      broadcasts: true
                      server-broadcasts: true
                      webhook-url: 'https://discord.com/api/webhooks/12345/fake'
                    creative:
                      servers: [build]
                      server-broadcasts: true
                      webhook-url: 'https://discord.com/api/webhooks/67890/fake'
                    quiet:
                      servers: [lobby]
                      webhook-url: 'https://discord.com/api/webhooks/98765/fake'
                """);
        var settings = new ConfigLoader().load(directory).discord;
        var posts = new LinkedBlockingQueue<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                var post = new ObjectMapper().readTree(exchange.getRequestBody());
                posts.add(exchange.getRequestURI().getPath() + "/" + post.path("username").asText()
                        + "/" + post.path("content").asText() + "/" + post.has("avatar_url"));
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        var hidden = new AtomicBoolean(true);
        try (var bridge = new DiscordIntegration(null, null, player -> hidden.get(), LoggerFactory.getLogger(getClass()))) {
            bridge.configure(settings, (name, endpoint) ->
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/" + name));
            var console = bridge.observer(stub(CommandSource.class, Map.of()));
            var player = stub(Player.class, Map.of("isActive", true));
            var global = new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.BROADCAST,
                    "broadcast", "Broadcast", "broadcast", ChannelScope.GLOBAL, UUID.randomUUID(),
                    "Console", "proxy", "", "", "News", Set.of(), null, Set.of());
            var targeted = new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.SERVER_BROADCAST,
                    "Lobby,survival,build,staff", "Broadcast", "broadcast", ChannelScope.SERVER, UUID.randomUUID(),
                    "Alice", "other", "", "", "Restart", Set.of(), null, Set.of());
            var vanished = bridge.observer(player);
            hidden.set(false);
            vanished.accept(targeted);
            console.accept(global);
            bridge.observer(player).accept(targeted);
            console.accept(new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.ALERT,
                    "alert", "Alert", "alert", ChannelScope.GLOBAL, UUID.randomUUID(),
                    "Console", "proxy", "", "", "Race · 1:00", Set.of(), null, Set.of()));
            for (String names : List.of("survival,build", "build")) {
                console.accept(new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.ALERT,
                        names, "Alert", "alert", ChannelScope.SERVER, UUID.randomUUID(),
                        "Console", "proxy", "", "", "Scoped · 3:10", Set.of(), null, Set.of()));
            }
            var expected = new java.util.HashSet<>(Set.of("/smp/Network/News/false", "/smp/Network/Race · 1:00/false",
                    "/smp/News from survival/**[survival]** Scoped · 3:10/false",
                    "/smp/News from Lobby, survival/**[Lobby, survival]** Restart/false",
                    "/creative/News from build/**[build]** Restart/false"));
            while (!expected.isEmpty()) {
                assertTrue(expected.remove(posts.poll(5, TimeUnit.SECONDS)));
            }
            assertNull(posts.poll(250, TimeUnit.MILLISECONDS));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void customChannelFormatsBothWebhookFieldsWithoutExpandingPlayerText() throws Exception {
        java.nio.file.Files.writeString(directory.resolve("config.yml"), """
                default-channel: builders
                channels:
                - id: builders
                  display-name: Builders
                  scope: GLOBAL
                  format: '<message>'
                  discord-username-format: '[<channel>] <name>'
                  discord-message-format: '**<server>** <message>'
                discord:
                  webhook-enabled: true
                  chat-allowed-mentions: []
                  routes:
                    smp:
                      servers: [lobby]
                      channels: [builders]
                      webhook-url: 'https://discord.com/api/webhooks/12345/fake'
                """);
        var settings = new ConfigLoader().load(directory).discord;
        var posts = new LinkedBlockingQueue<JsonNode>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                posts.add(new ObjectMapper().readTree(exchange.getRequestBody()));
                exchange.sendResponseHeaders(204, -1);
            }
        });
        server.start();
        try (var bridge = new DiscordIntegration(null, null, player -> false, LoggerFactory.getLogger(getClass()))) {
            bridge.configure(settings, (name, endpoint) -> URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
            var sender = stub(Player.class, Map.of("isActive", true, "isOnlineMode", true));
            var message = new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                    "builders", "Builders", "builders", ChannelScope.GLOBAL, UUID.randomUUID(),
                    "Alice", "lobby", "", "", "$1 <name> \\ <server>", Set.of(), null, Set.of());
            bridge.observer(sender).accept(message);
            var post = posts.poll(5, TimeUnit.SECONDS);
            assertNotNull(post);
            assertEquals("[]", post.at("/allowed_mentions/parse").toString());
            assertEquals("[Builders] Alice", post.get("username").asText());
            assertEquals("**lobby** " + message.content(), post.get("content").asText());
            assertEquals("a".repeat(78) + "…", DiscordWebhook.render("a".repeat(78) + "🌙<name>", message, 80));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void chatMentionTypesRequireExplicitValidNames() throws Exception {
        var file = directory.resolve("config.yml");
        java.nio.file.Files.writeString(file, "discord:\n  chat-allowed-mentions: [everyone, users]\n");
        assertEquals(Set.of("everyone", "users"), new ConfigLoader().load(directory).discord.chatAllowedMentions);
        java.nio.file.Files.writeString(file, "discord:\n  chat-allowed-mentions: [here]\n");
        assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));
    }

    @Test
    void webhookFiltersBeforeQueueingAndRetriesInOrder() throws Exception {
        var config = settings();
        var hidden = new AtomicBoolean(true);
        var online = new AtomicBoolean(true);
        Player sender = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class[]{Player.class},
                (proxy, method, args) -> method.getName().equals("isActive") || online.get());
        var posts = new LinkedBlockingQueue<JsonNode>();
        var first = new AtomicBoolean(true);
        var json = new ObjectMapper();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                posts.add(json.readTree(exchange.getRequestBody()));
                exchange.getResponseHeaders().set("Retry-After", "0.1");
                exchange.sendResponseHeaders(first.getAndSet(false) ? 429 : 204, -1);
            }
        });
        server.start();
        try (var bridge = new DiscordIntegration(null, null, player -> hidden.get(),
                LoggerFactory.getLogger(getClass()))) {
            bridge.configure(config, (name, endpoint) -> URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
            var vanished = bridge.observer(sender);
            hidden.set(false);
            UUID id = UUID.randomUUID();
            vanished.accept(chat(id, RouteKind.CHANNEL, "lobby", "hidden"));
            var publish = bridge.observer(sender);
            for (var route : RouteKind.values()) {
                if (route != RouteKind.CHANNEL) {
                    publish.accept(chat(id, route, "lobby", "private"));
                }
            }
            publish.accept(chat(id, RouteKind.CHANNEL, "other", "excluded"));
            String mentions = "@everyone @here <@123456789012345678> <@&223456789012345678>";
            publish.accept(chat(id, RouteKind.CHANNEL, "lobby", mentions));
            publish.accept(chat(UUID.nameUUIDFromBytes(new byte[0]), RouteKind.CHANNEL, "lobby", "offline UUID"));
            online.set(false);
            publish.accept(chat(id, RouteKind.CHANNEL, "lobby", "offline player"));
            publish.accept(new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL, "local",
                    "Local", "local", ChannelScope.SERVER, id, "Alice", "lobby", "", "", "local", Set.of(), null, Set.of()));
            JsonNode post = posts.poll(5, TimeUnit.SECONDS);
            assertNotNull(post);
            assertEquals(mentions, post.get("content").asText());
            assertEquals("[G] Alice", post.get("username").asText());
            assertEquals("https://mc-heads.net/avatar/" + id + "/128", post.get("avatar_url").asText());
            assertEquals(json.readTree("[\"users\"]"), post.at("/allowed_mentions/parse"));
            assertEquals(post, posts.poll(5, TimeUnit.SECONDS));
            for (String expected : List.of("offline UUID", "offline player")) {
                var fallback = posts.poll(5, TimeUnit.SECONDS);
                assertEquals(expected, fallback.get("content").asText());
                assertEquals(config.fallbackAvatarUrl, fallback.get("avatar_url").asText());
            }
            assertEquals("Alice", posts.poll(5, TimeUnit.SECONDS).get("username").asText());
        } finally {
            server.stop(0);
        }
    }

    private static ApprovedMessage chat(UUID id, RouteKind kind, String server, String text) {
        return new ApprovedMessage(UUID.randomUUID(), Instant.now(), kind, "global", "Global", "global",
                ChannelScope.GLOBAL, id, "Alice", server, "", "", text, Set.of(), null, Set.of());
    }

    @Test
    void rosterExcludesHiddenAndUnlistedPlayersAndSupportsServerFilter() throws Exception {
        var config = Set.of("lobby", "empty");
        var lobby = new ServerInfo("lobby", new InetSocketAddress(25565));
        var other = new ServerInfo("staff", new InetSocketAddress(25566));
        var empty = new ServerInfo("empty", new InetSocketAddress(25567));
        var servers = List.of(lobby, other, empty).stream()
                .map(info -> stub(RegisteredServer.class, Map.of("getServerInfo", info))).toList();
        Player hidden = player("Hidden", lobby);
        var proxy = stub(ProxyServer.class, Map.of("getAllServers", servers,
                "getAllPlayers", List.of(player("Alice", lobby), hidden, player("Bob", other))));
        var embed = DiscordBot.roster(proxy, config, p -> p == hidden, null);
        assertEquals("Players online · 1", embed.getTitle());
        assertEquals(2, embed.getFields().size());
        assertEquals("empty (0)", embed.getFields().getFirst().getName());
        assertEquals("No players online", embed.getFields().getFirst().getValue());
        assertEquals("lobby (1)", embed.getFields().getLast().getName());
        assertEquals("`Alice`", embed.getFields().getLast().getValue());
        var filtered = DiscordBot.roster(proxy, config, p -> p == hidden, "LOBBY");
        assertEquals(1, filtered.getFields().size());
        assertEquals("lobby (1)", filtered.getFields().getFirst().getName());
        assertEquals("No matching Minecraft servers.",
                DiscordBot.roster(proxy, config, p -> false, "staff").getDescription());
        var roster = DiscordBot.render(Map.of("a".repeat(238) + "🌙X", List.of()));
        assertEquals("a".repeat(238) + "… (0)", roster.getFields().getFirst().getName());
        var large = DiscordBot.render(Map.of("lobby", java.util.Collections.nCopies(500, "Username")));
        assertTrue(large.getFields().getFirst().getValue().endsWith(" more"));
        var many = new java.util.TreeMap<String, List<String>>();
        for (int i = 0; i < 30; i++) {
            many.put("server" + i, List.of());
        }
        var truncated = DiscordBot.render(many);
        assertEquals(25, truncated.getFields().size());
        assertNotNull(truncated.getFooter());
    }

    @Test
    void commandRolesCheckBeforeRosterLookupAndReloadWithoutChangingRegistration() throws Exception {
        var command = DiscordCommand.find("list");
        assertEquals("list", command.definition().getName());
        assertNull(DiscordCommand.find("missing"));
        var proxy = stub(ProxyServer.class, Map.of("getAllServers", List.of(), "getAllPlayers", List.of()));
        var fields = new java.util.HashMap<String, Object>();
        var interaction = stub(SlashCommandInteraction.class, fields);
        var loader = new ConfigLoader();
        fields.put("getGuild", guild("223456789012345678"));
        var config = routed(true);
        assertEquals("Players online · 0", command.reply(interaction, config, context(proxy)).getTitle());

        var file = directory.resolve("config.yml");
        java.nio.file.Files.writeString(file, """
                discord:
                  bot-enabled: true
                  bot-token: 'fake'
                  routes:
                    smp:
                      servers: [lobby]
                      command-channels: ['223456789012345678']
                  command-roles:
                    list: ['123456789012345678', '223456789012345678']
                """);
        config = loader.load(directory).discord;
        // No proxy is available to denied callers, so even attempting a roster lookup fails the test.
        assertEquals("Access denied", command.reply(interaction, config, null).getTitle());
        var unrelated = stub(Role.class, Map.of("getId", "323456789012345678"));
        fields.put("getMember", stub(Member.class, Map.of("getRoles", List.of(unrelated))));
        assertEquals("Access denied", command.reply(interaction, config, null).getTitle());
        var matching = stub(Role.class, Map.of("getId", "223456789012345678"));
        fields.put("getMember", stub(Member.class, Map.of("getRoles", List.of(unrelated, matching))));
        assertEquals("Players online · 0", command.reply(interaction, config, context(proxy)).getTitle());

        for (String rule : List.of("lisst: ['123456789012345678']", "list: []", "list: [staff]", "list: null")) {
            java.nio.file.Files.writeString(file, "discord:\n  command-roles:\n    " + rule + "\n");
            assertThrows(IllegalArgumentException.class, () -> loader.load(directory));
        }
    }

    @Test
    void inboundOnlyAcceptsHumanMessagesFromConfiguredChannelsAcrossGuilds() throws Exception {
        var config = routed(true);
        var fields = new java.util.HashMap<String, Object>();
        fields.put("isFromGuild", true);
        fields.put("getGuild", stub(Guild.class, Map.of("getId", "123456789012345678")));
        fields.put("getChannelId", "223456789012345678");
        fields.put("getAuthor", stub(User.class, Map.of("isBot", false)));
        fields.put("isWebhookMessage", false);
        fields.put("getType", MessageType.DEFAULT);
        var message = stub(Message.class, fields);
        assertTrue(DiscordBot.accepts(config, message));
        fields.put("isWebhookMessage", true);
        assertFalse(DiscordBot.accepts(config, message));
        fields.put("isWebhookMessage", false);
        fields.put("isFromGuild", false);
        assertFalse(DiscordBot.accepts(config, message));
        fields.put("isFromGuild", true);
        fields.put("getGuild", guild("423456789012345678"));
        fields.put("getChannelId", "423456789012345678");
        assertTrue(DiscordBot.accepts(config, message));
        fields.put("getChannelId", "923456789012345678");
        assertFalse(DiscordBot.accepts(config, message));
        fields.put("getChannelId", "323456789012345678");
        assertTrue(DiscordBot.accepts(config, message));
        fields.put("getAuthor", stub(User.class, Map.of("isBot", true)));
        assertFalse(DiscordBot.accepts(config, message));
    }

    private static Guild guild(String... channels) {
        var ids = Set.of(channels);
        var channel = stub(GuildChannel.class, Map.of());
        return (Guild) Proxy.newProxyInstance(Guild.class.getClassLoader(), new Class[]{Guild.class},
                (proxy, method, args) -> method.getName().equals("getGuildChannelById") && ids.contains(args[0])
                        ? channel : null);
    }

    @Test
    void commandsOnlyExposeBackendsLinkedToTheInvokingGuild() throws Exception {
        var file = directory.resolve("config.yml");
        java.nio.file.Files.writeString(file, """
                discord:
                  bot-enabled: true
                  bot-token: fake
                  guild-id: '123456789012345678'
                  routes:
                    smp:
                      servers: [Lobby]
                      talkback:
                        '223456789012345678': global
                    creative:
                      servers: [build]
                      command-channels: ['323456789012345678']
                    private:
                      servers: [staff]
                      webhook-url: 'https://discord.com/api/webhooks/12345/fake'
                """);
        var config = new ConfigLoader().load(directory).discord;
        assertFalse(java.nio.file.Files.readString(file).contains("guild-id"));
        assertFalse(config.talkback().containsKey("323456789012345678"));
        var lobby = new ServerInfo("lobby", new InetSocketAddress(25565));
        var build = new ServerInfo("build", new InetSocketAddress(25566));
        var servers = List.of(lobby, build).stream()
                .map(info -> stub(RegisteredServer.class, Map.of("getServerInfo", info))).toList();
        var proxy = stub(ProxyServer.class, Map.of("getAllServers", servers,
                "getAllPlayers", List.of(player("Alice", lobby), player("Bob", build))));
        var fields = new java.util.HashMap<String, Object>();
        var interaction = stub(SlashCommandInteraction.class, fields);
        var command = DiscordCommand.LIST;
        fields.put("getGuild", guild("223456789012345678"));
        var first = command.reply(interaction, config, context(proxy));
        assertEquals(1, first.getFields().size());
        assertEquals("`Alice`", first.getFields().getFirst().getValue());
        fields.put("getGuild", guild("323456789012345678"));
        var second = command.reply(interaction, config, context(proxy));
        assertEquals(1, second.getFields().size());
        assertEquals("`Bob`", second.getFields().getFirst().getValue());
        assertEquals(Set.of("lobby", "build"),
                DiscordBot.linkedServers(config, guild("223456789012345678", "323456789012345678")));
        fields.put("getGuild", guild("923456789012345678"));
        assertEquals("Access denied", command.reply(interaction, config, null).getTitle());
    }

    @Test
    void groupedLinkCodesAcceptManualEntryButExpireAfterFiveMinutes() throws Exception {
        var clock = new dev.tkkr.moonbase.MutableClock(Instant.EPOCH);
        var state = new DiscordState(directory.resolve("discord.properties"), clock);
        var alex = stub(Player.class, Map.of("getUniqueId", UUID.randomUUID(), "isActive", true));
        var bob = stub(Player.class, Map.of("getUniqueId", UUID.randomUUID(), "isActive", true));
        String first = state.issue(alex);
        String second = state.issue(bob);
        assertTrue(first.matches("[A-HJKMNP-Z2-9]{4}-[A-HJKMNP-Z2-9]{4}"));
        assertNotEquals(first, second);
        assertNull(state.link(first + "X", "123", p -> true));
        assertNull(state.link(first.replace("-", "--"), "123", p -> true));
        String compact = first.replace("-", "").toLowerCase(java.util.Locale.ROOT);
        assertSame(alex, state.link(" " + compact + " ", "123", p -> true));
        assertNull(state.link(first, "456", p -> true));
        assertSame(bob, state.link(second.replace('-', ' '), "456", p -> true));
        state.unlink("123");
        String expired = state.issue(alex);
        clock.advance(300);
        assertNull(state.link(expired, "123", p -> true));
    }

    @Test
    void failedLinksAreLimitedPerDiscordAccountWithoutConsumingTheCode() throws Exception {
        var clock = new dev.tkkr.moonbase.MutableClock(Instant.EPOCH);
        var state = new DiscordState(directory.resolve("discord.properties"), clock);
        var alex = stub(Player.class, Map.of("getUniqueId", UUID.randomUUID(), "isActive", true));
        var bob = stub(Player.class, Map.of("getUniqueId", UUID.randomUUID(), "isActive", true));
        String code = state.issue(alex);
        for (int i = 0; i < 5; i++) {
            assertFalse(state.limited("123"));
            assertNull(state.link("0000-0000", "123", p -> true));
        }
        assertTrue(state.limited("123"));
        assertNull(state.link(code, "123", p -> true));
        assertSame(bob, state.link(state.issue(bob), "456", p -> true));
        clock.advance(59);
        assertTrue(state.limited("123"));
        clock.advance(1);
        assertSame(alex, state.link(code, "123", p -> true));
        state.expire();
    }

    @Test
    void accountsRequireFreshCodesAndDoNotReplaceEitherIdentity() throws Exception {
        var file = directory.resolve("discord.properties");
        var clock = java.time.Clock.systemUTC();
        var state = new DiscordState(file, clock);
        var alex = stub(Player.class, Map.of("getUniqueId", UUID.randomUUID(), "isActive", true));
        var bob = stub(Player.class, Map.of("getUniqueId", UUID.randomUUID(), "isActive", true));
        String expired = state.issue(alex);
        String code = state.issue(alex);
        assertNotEquals(expired, code);
        assertNull(state.link(expired, "123", p -> true));
        assertNull(state.link(code, "123", p -> false));
        assertSame(alex, state.link(code, "123", p -> true));
        assertNull(state.issue(alex));
        assertNull(state.link(code, "456", p -> true));
        assertNull(state.link(state.issue(bob), "123", p -> true));
        state.board("channel", "message");
        assertFalse(java.nio.file.Files.readString(file).contains(code));

        var reopened = new DiscordState(file, clock);
        assertEquals(alex.getUniqueId(), reopened.minecraft("123"));
        assertEquals("123", reopened.account(alex.getUniqueId()));
        assertEquals("message", reopened.board("channel"));
        assertNull(reopened.notifications(alex.getUniqueId()));
        assertTrue(reopened.notifications(alex.getUniqueId(), true));
        assertEquals("123", reopened.notifications(alex.getUniqueId()));
        reopened.unlink("123");
        assertNull(reopened.minecraft("123"));
        assertNull(reopened.notifications(alex.getUniqueId()));
        assertNull(new DiscordState(file, clock).account(alex.getUniqueId()));
        String cancelled = reopened.issue(alex);
        reopened.unlink(alex.getUniqueId());
        assertNull(reopened.link(cancelled, "123", p -> true));
        var offline = stub(Player.class, Map.of("getUniqueId", UUID.randomUUID(), "isActive", false));
        assertNull(reopened.link(reopened.issue(offline), "123", p -> true));
    }

    @Test
    void statusChannelIsSeparateFromCommandAccessAndFollowsOnlyItsRoute() throws Exception {
        var file = directory.resolve("config.yml");
        String yaml = """
                discord:
                  bot-enabled: true
                  bot-token: fake
                  routes:
                    smp:
                      servers: [Lobby]
                      status-channel: '123456789012345678'
                    creative:
                      servers: [creative]
                      command-channels: ['223456789012345678']
                """;
        java.nio.file.Files.writeString(file, yaml);
        var config = new ConfigLoader().load(directory).discord;
        assertEquals(Map.of("123456789012345678", Set.of("lobby")), config.statusChannels());
        assertTrue(DiscordBot.linkedServers(config, guild("123456789012345678")).isEmpty());
        java.nio.file.Files.writeString(file, yaml.replace("command-channels: ['223456789012345678']",
                "status-channel: '123456789012345678'"));
        assertThrows(IllegalArgumentException.class, () -> new ConfigLoader().load(directory));

        var lobby = new ServerInfo("lobby", new InetSocketAddress(25565));
        var creative = new ServerInfo("creative", new InetSocketAddress(25566));
        var proxy = stub(ProxyServer.class, Map.of("getAllPlayers", List.of(
                player("Alice", lobby), player("Hidden", lobby), player("Bob", creative))));
        var monitor = new DiscordStatus(proxy, p -> p.getUsername().equals("Hidden"), LoggerFactory.getLogger(getClass()));
        var changes = new java.util.ArrayList<String>();
        java.util.function.BiConsumer<String, Boolean> changed = (server, online) -> changes.add(server + online);
        monitor.record(Map.of("lobby", true, "creative", true), changed);
        var embed = monitor.embed(Set.of("lobby"));
        assertTrue(embed.getDescription().contains("1 online"));
        assertFalse(embed.getDescription().contains("creative"));
        monitor.record(Map.of("lobby", false), changed);
        assertTrue(changes.isEmpty());
        monitor.record(Map.of("lobby", false), changed);
        assertTrue(monitor.embed(Set.of("lobby")).getDescription().contains("Unreachable"));
        monitor.record(Map.of("lobby", false), changed);
        monitor.record(Map.of("lobby", true), changed);
        assertEquals(List.of("lobbyfalse", "lobbytrue"), changes);
    }

    @Test
    @SuppressWarnings("unchecked")
    void privateNotificationsRecheckConsentAfterOpeningTheChannelAndSuppressMentions() throws Exception {
        var links = new DiscordState(directory.resolve("discord.properties"), java.time.Clock.systemUTC());
        var id = UUID.randomUUID();
        var player = stub(Player.class, Map.of("getUniqueId", id, "isActive", true));
        links.link(links.issue(player), "123", p -> true);
        var events = new java.util.ArrayList<String>();
        var action = Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{MessageCreateAction.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "setAllowedMentions" -> assertEquals(Set.of(), args[0]);
                        case "setSuppressEmbeds" -> assertEquals(true, args[0]);
                        case "queue" -> events.add("sent");
                        default -> fail(method.getName());
                    }
                    return proxy;
                });
        var channel = stub(PrivateChannel.class, Map.of("sendMessage", action));
        var opening = new java.util.concurrent.atomic.AtomicReference<java.util.function.Consumer<PrivateChannel>>();
        var request = Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{CacheRestAction.class},
                (proxy, method, args) -> {
                    assertEquals("queue", method.getName());
                    opening.set((java.util.function.Consumer<PrivateChannel>) args[0]);
                    return null;
                });
        var session = stub(JDA.class, Map.of("openPrivateChannelById", request));
        Runnable send = () -> DiscordBot.sendPrivate(session, "123", "hello @everyone",
                () -> "123".equals(links.notifications(id)), error -> fail(error));
        send.run();
        assertNull(opening.get());
        links.notifications(id, true);
        send.run();
        opening.getAndSet(null).accept(channel);
        assertEquals(List.of("sent"), events);
        send.run();
        links.unlink(id);
        opening.get().accept(channel);
        assertEquals(List.of("sent"), events);
    }

    @Test
    void linkedMessagesUseTheRealRouterAndMailboxWithVisibilityAndGuildChecks() throws Exception {
        var sender = UUID.randomUUID();
        var recipient = UUID.randomUUID();
        var source = stub(Player.class, Map.of("getUniqueId", sender, "isActive", true));
        var target = stub(Player.class, Map.of("getUniqueId", recipient, "getUsername", "Bob", "isActive", true,
                "getCurrentServer", Optional.of(stub(ServerConnection.class, Map.of("getServerInfo",
                        new ServerInfo("lobby", new InetSocketAddress(25566)))))));
        var connected = new AtomicBoolean(true);
        ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{ProxyServer.class},
                (ignored, method, args) -> connected.get() && (recipient.equals(args[0]) || "Bob".equals(args[0]))
                        ? Optional.of(target) : Optional.empty());
        var clock = java.time.Clock.systemUTC();
        var links = new DiscordState(directory.resolve("discord.properties"), clock);
        links.link(links.issue(source), "123", p -> true);
        var config = new ConfigLoader().load(directory);
        var repository = new dev.tkkr.moonbase.core.service.InMemorySocialRepository();
        var muted = new AtomicBoolean();
        var channels = new ChannelRegistry(config.channelDefinitions());
        var states = new PlayerStateService(repository, channels, config.defaultChannel, true);
        repository.createGroup(recipient, "Shared", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        states.activate(recipient);
        states.load(recipient).toCompletableFuture().join();
        var router = new dev.tkkr.moonbase.core.service.ChatRouter(channels,
                (s, permission, bypass, link) -> java.util.concurrent.CompletableFuture.completedFuture(muted.get()
                        ? dev.tkkr.moonbase.core.model.AccessDecision.deny(dev.tkkr.moonbase.core.model.DenialReason.MUTED)
                        : dev.tkkr.moonbase.core.model.AccessDecision.allow("", "")),
                states, config.policy(), clock, "bypass");
        var transport = new dev.tkkr.moonbase.core.service.LocalMessageTransport();
        var published = new java.util.ArrayList<ApprovedMessage>();
        transport.start(published::add);
        var chat = new dev.tkkr.moonbase.velocity.service.VelocityChatService(proxy, router, transport,
                null, null, null, null, null, null, 4, java.time.Duration.ofSeconds(5));
        var store = new dev.tkkr.moonbase.utility.FileMailStore(directory.resolve("mail.properties"), clock, Runnable::run);
        var mail = new dev.tkkr.moonbase.velocity.service.MailService(proxy, store, null, chat, null,
                LoggerFactory.getLogger(getClass()), config.utilities.settings());
        var notices = new java.util.ArrayList<String>();
        mail.onDelivery((id, senderId, text) -> notices.add(text));
        var messages = new DiscordMessages((id, name, server, command, restrictions) ->
                new dev.tkkr.moonbase.core.model.SenderContext(id, name, server, java.net.InetAddress.getLoopbackAddress(),
                        Map.of(), false), chat, mail, config.commandRestrictions.settings());
        var activity = (dev.tkkr.moonbase.velocity.storage.ActivityStore) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class[]{dev.tkkr.moonbase.velocity.storage.ActivityStore.class}, (ignored, method, args) -> {
                    boolean alice = sender.equals(args[0]);
                    var view = new dev.tkkr.moonbase.utility.PlayerActivity.View(alice ? sender : recipient,
                            alice ? "Alice" : "Bob", "lobby", Instant.EPOCH, false, Map.of("lobby", 123L), false, null);
                    return java.util.concurrent.CompletableFuture.completedFuture(
                            new dev.tkkr.moonbase.velocity.storage.ActivityStore.Lookup(view));
                });
        var hidden = new AtomicBoolean();
        var context = new DiscordCommand.Context(proxy, p -> hidden.get(), null, activity, links, null, null, () -> messages);
        Set<String> servers = Set.of("lobby");
        assertFalse(messages.send(context, Set.of("other"), sender, "123", "Bob", "secret", false));
        hidden.set(true);
        assertFalse(messages.send(context, servers, sender, "123", "Bob", "secret", false));
        hidden.set(false);
        muted.set(true);
        assertFalse(messages.send(context, servers, sender, "123", "Bob", "muted", false));
        muted.set(false);
        states.setIgnoring(recipient, sender, true).toCompletableFuture().join();
        assertFalse(messages.send(context, servers, sender, "123", "Bob", "ignored", false));
        states.setIgnoring(recipient, sender, false).toCompletableFuture().join();
        states.setAudience(recipient, "dmtoggle", RequestAudience.GROUP).toCompletableFuture().join();
        assertFalse(messages.send(context, servers, sender, "123", "Bob", "unrelated", false));
        repository.joinGroup(sender, "Shared", null, false, clock.instant()).toCompletableFuture().join();
        assertTrue(messages.send(context, servers, sender, "123", "Bob", "Hello :skull:", false));
        assertEquals(1, published.size());
        assertEquals("[Discord] Hello 💀", published.getFirst().content());
        assertEquals(Set.of(sender, recipient), published.getFirst().recipients());
        connected.set(false);
        states.remove(recipient);
        assertFalse(messages.send(context, servers, sender, "123", "Bob", "offline", false));
        repository.setDirectMessagesEnabled(recipient, false);
        assertFalse(messages.send(context, servers, sender, "123", "Bob", "private", true));
        repository.setDirectMessagesEnabled(recipient, true);
        assertTrue(messages.send(context, servers, sender, "123", "Bob", "letter", true));
        assertFalse(messages.send(context, servers, sender, "123", "Bob", "cooldown", true));
        assertEquals(1, notices.size());
        assertEquals(1, mail.unread(recipient).toCompletableFuture().join());
        links.unlink(sender);
        assertFalse(messages.send(context, servers, sender, "123", "Bob", "stale", true));
        mail.close();
    }

    @Test
    void profileAndPlaytimeNeverRevealOtherServersOrTheirTotals() {
        var view = new dev.tkkr.moonbase.utility.PlayerActivity.View(UUID.randomUUID(), "Alex", "staff",
                Instant.EPOCH, false, Map.of("Lobby", 20_000L, "lobby", 40_000L, "staff", 9_000_000L), false, null);
        assertEquals("Player unavailable", DiscordCommand.SEEN.describe(view, Set.of("lobby"), null, null).getTitle());
        assertTrue(DiscordCommand.SEEN.describe(view, Set.of("staff"), null, null).getDescription().contains("<t:0:R>"));
        for (var command : List.of(DiscordCommand.PROFILE, DiscordCommand.PLAYTIME)) {
            var embed = command.describe(view, Set.of("lobby"), null, null);
            assertEquals("1m 0s", embed.getFields().getFirst().getValue());
            assertFalse(embed.toData().toString().contains("staff"));
            if (command == DiscordCommand.PLAYTIME) {
                assertEquals(1, embed.getDescription().lines().count());
                assertTrue(embed.getDescription().contains("1m 0s"));
            }
            assertEquals("Player unavailable", command.describe(view, Set.of("other"), null, null).getTitle());
        }
        for (var command : DiscordCommand.values()) {
            assertEquals(command.key, command.definition().getName());
        }
    }

    private static Player player(String name, ServerInfo info) {
        return stub(Player.class, Map.of("getUsername", name, "getCurrentServer",
                Optional.of(stub(ServerConnection.class, Map.of("getServerInfo", info)))));
    }

    private static <T> T stub(Class<T> type, Map<String, Object> values) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class[]{type},
                (proxy, method, args) -> values.get(method.getName())));
    }
}
