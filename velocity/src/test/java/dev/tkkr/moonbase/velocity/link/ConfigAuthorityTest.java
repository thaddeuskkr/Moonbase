package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import dev.tkkr.moonbase.link.BackendCompatibility;
import dev.tkkr.moonbase.link.BackendSettings;
import dev.tkkr.moonbase.link.ConfigRequest;
import dev.tkkr.moonbase.link.LinkAuthentication;
import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.velocity.config.ConfigLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigAuthorityTest {
    private final byte[] secret = LinkAuthentication.secret("config-authority-test-only-32-bytes");
    private URI endpoint;

    @Test
    void rejectsReplayAndAuthenticatesConditionalPollsAcrossReload(@TempDir Path directory) throws Exception {
        var server = (RegisteredServer) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{RegisteredServer.class}, (proxy, method, args) -> null);
        var velocity = (ProxyServer) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{ProxyServer.class}, (proxy, method, args) -> Optional.of(server));
        var config = new ConfigLoader().load(directory);
        config.backendLink.port = 0;
        var logs = new CopyOnWriteArrayList<String>();
        var report = new BackendCompatibility("Fabric", "26.4", Map.of("create", "1"), "1.2.3");
        byte[] body = report.encode();
        String revision = ConfigRequest.revision(body);
        var bytes = HttpResponse.BodyHandlers.ofByteArray();
        var now = new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());
        try (var authority = new ConfigAuthority(velocity, config, new MoonbaseLog(logs::add, warning -> {}), secret, now::get);
             var client = HttpClient.newHttpClient()) {
            endpoint = URI.create("http://127.0.0.1:" + authority.port() + LinkAuthentication.CONFIG_PATH);
            assertEquals(null, authority.health("lobby"));
            assertFalse(authority.limbo("lobby"));
            var replacement = new ConfigLoader().load(directory);
            replacement.backendLink.limboServers = java.util.Set.of("lobby");
            authority.update(replacement);
            assertTrue(authority.limbo("LOBBY"));
            assertFalse(authority.limbo("lobby2"));
            var first = request(new ConfigRequest(System.currentTimeMillis(), UUID.randomUUID(), "", revision), body, secret);
            var initial = client.send(first, bytes);
            assertEquals(200, initial.statusCode());
            assertFalse(authority.limbo("lobby"));
            assertEquals(report, authority.compatibility("lobby"));
            assertEquals(false, authority.health("lobby").current());
            var replay = client.send(first, bytes);
            assertEquals(ConfigRequest.STALE, replay.statusCode());
            assertTrue(LinkAuthentication.verify(secret, "stale", "lobby", first.headers()
                    .firstValue(LinkAuthentication.NONCE).orElseThrow(), replay.body(),
                    replay.headers().firstValue(LinkAuthentication.SIGNATURE).orElseThrow()));
            var stale = new ConfigRequest(System.currentTimeMillis() - 20000, UUID.randomUUID(), "", revision);
            assertEquals(ConfigRequest.STALE, client.send(request(stale, body, secret), bytes).statusCode());
            // A backend clock that steps back inside the window is still accepted.
            var earlier = new ConfigRequest(System.currentTimeMillis() - 5000, UUID.randomUUID(), "", revision);
            assertEquals(200, client.send(request(earlier, body, secret), bytes).statusCode());
            var mismatched = new ConfigRequest(System.currentTimeMillis(), UUID.randomUUID(), "",
                    ConfigRequest.revision(new byte[0]));
            assertEquals(403, client.send(request(mismatched, body, secret), bytes).statusCode());
            String settings = ConfigRequest.revision(initial.body());
            var poll = new ConfigRequest(System.currentTimeMillis(), UUID.randomUUID(), settings, revision);
            assertEquals(403, client.send(request(poll, null, new byte[32]), bytes).statusCode());
            var unchanged = client.send(request(poll, null, secret), bytes);
            assertEquals(304, unchanged.statusCode());
            assertTrue(authority.health("lobby").current());
            assertEquals("1.2.3", authority.health("lobby").report().moonbaseVersion());
            assertEquals(0, unchanged.body().length);
            assertTrue(LinkAuthentication.verify(secret, "unchanged", "lobby", poll.nonce(), unchanged.body(),
                    unchanged.headers().firstValue(LinkAuthentication.SIGNATURE).orElseThrow()));
            assertEquals(1, logs.stream().filter(line -> line.contains("linked from")).count());
            assertEquals(report, authority.compatibility("lobby"));
            now.addAndGet(16_000);
            assertTrue(authority.health("LOBBY").stale());
            assertFalse(authority.limbo("lobby"));
            assertTrue(authority.reported("LOBBY"));
            assertEquals(report, authority.health("lobby").report());
            assertEquals(null, authority.compatibility("lobby"));
            now.set(System.currentTimeMillis());
            config.formats.responsePrefix = "changed";
            authority.update(config);
            assertEquals(false, authority.health("lobby").current());
            var refresh = new ConfigRequest(System.currentTimeMillis(), UUID.randomUUID(), settings, revision);
            var changed = client.send(request(refresh, null, secret), bytes);
            assertEquals(200, changed.statusCode());
            assertEquals("changed", BackendSettings.decode(changed.body()).prefix());
            var missing = new ConfigRequest(System.currentTimeMillis(), UUID.randomUUID(), settings,
                    ConfigRequest.revision(new byte[0]));
            assertEquals(409, client.send(request(missing, null, secret), bytes).statusCode());
            assertEquals(report, authority.compatibility("lobby"));
        }
    }

    private HttpRequest request(ConfigRequest request, byte[] report, byte[] key) {
        var builder = HttpRequest.newBuilder(endpoint)
                .header(LinkAuthentication.BACKEND, "lobby")
                .header(LinkAuthentication.NONCE, request.nonce())
                .header(LinkAuthentication.SIGNATURE, LinkAuthentication.sign(key, report == null ? "poll" : "request",
                        "lobby", request.nonce(), report == null ? new byte[0] : report));
        return (report == null ? builder.GET() : builder.POST(HttpRequest.BodyPublishers.ofByteArray(report))).build();
    }
}
