package dev.tkkr.moonbase.link;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendLinkTest {
    @Test
    void retriesAnUpdateAfterTheFirstResponseBodyStalls() throws Exception {
        String secret = "local-config-test-secret-at-least-32-bytes";
        var configured = new BackendSettings("[network]", true, Map.of("hello", "Welcome"));
        byte[] payload = configured.encode();
        var attempts = new AtomicInteger();
        var releaseStalledBody = new CountDownLatch(1);
        var connected = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        server.createContext(LinkAuthentication.CONFIG_PATH, exchange -> {
            try (exchange) {
                if (attempts.incrementAndGet() == 1) {
                    exchange.sendResponseHeaders(200, payload.length);
                    exchange.getResponseBody().flush();
                    try {
                        releaseStalledBody.await();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    return;
                }
                String nonce = exchange.getRequestHeaders().getFirst(LinkAuthentication.NONCE);
                exchange.getResponseHeaders().set(LinkAuthentication.SIGNATURE, LinkAuthentication.sign(
                        LinkAuthentication.secret(secret), "response", "lobby", nonce, payload));
                exchange.sendResponseHeaders(200, payload.length);
                exchange.getResponseBody().write(payload);
            }
        });
        server.start();

        try (var link = new BackendLink(Map.of(
                "MOONBASE_PROXY_URL", "http://127.0.0.1:" + server.getAddress().getPort(),
                "MOONBASE_BACKEND_ID", "lobby",
                "MOONBASE_LINK_SECRET", secret), BackendSettings.UNAVAILABLE, new MoonbaseLog(message -> {
                    if (message.startsWith("Moonbase configuration link is connected")) {
                        connected.countDown();
                    }
                }, message -> {}))) {
            assertTrue(connected.await(13, TimeUnit.SECONDS), "The link should retry without the first body finishing");
            assertEquals(configured, link.settings());
        } finally {
            releaseStalledBody.countDown();
            server.stop(0);
            executor.shutdownNow();
        }
    }

    @Test
    void sendsTheSignedCompatibilityReportWhenItChanges() throws Exception {
        String secret = "local-config-test-secret-at-least-32-bytes";
        byte[] payload = new BackendSettings("", true, Map.of()).encode();
        var report = new BackendCompatibility("NeoForge", "26.1", Map.of("create", "6.0.1", "ae2", ""));
        var received = new java.util.concurrent.LinkedBlockingQueue<BackendCompatibility>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        server.createContext(LinkAuthentication.CONFIG_PATH, exchange -> {
            try (exchange) {
                String nonce = exchange.getRequestHeaders().getFirst(LinkAuthentication.NONCE);
                byte[] body = exchange.getRequestBody().readAllBytes();
                if ("POST".equals(exchange.getRequestMethod()) && body.length > 0 && LinkAuthentication.verify(
                        LinkAuthentication.secret(secret), "request", "lobby", nonce, body,
                        exchange.getRequestHeaders().getFirst(LinkAuthentication.SIGNATURE))) {
                    received.add(BackendCompatibility.decode(body));
                }
                exchange.getResponseHeaders().set(LinkAuthentication.SIGNATURE, LinkAuthentication.sign(
                        LinkAuthentication.secret(secret), "response", "lobby", nonce, payload));
                exchange.sendResponseHeaders(200, payload.length);
                exchange.getResponseBody().write(payload);
            }
        });
        server.start();
        try (var link = new BackendLink(Map.of(
                "MOONBASE_PROXY_URL", "http://127.0.0.1:" + server.getAddress().getPort(),
                "MOONBASE_BACKEND_ID", "lobby",
                "MOONBASE_LINK_SECRET", secret), BackendSettings.UNAVAILABLE, MoonbaseLog.NONE)) {
            link.report(report);
            assertEquals(report, received.poll(10, TimeUnit.SECONDS));
        } finally {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    @Test
    void pollsWithoutBodiesAndResendsTheReportAfterProxyRestart() throws Exception {
        String secret = "local-config-test-secret-at-least-32-bytes";
        byte[] key = LinkAuthentication.secret(secret);
        var report = new BackendCompatibility("Paper", "26.4", Map.of());
        byte[] settings = new BackendSettings("first", true, Map.of()).encode();
        byte[] updated = new BackendSettings("second", true, Map.of()).encode();
        var polls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(LinkAuthentication.CONFIG_PATH, exchange -> {
            try (exchange) {
                String nonce = exchange.getRequestHeaders().getFirst(LinkAuthentication.NONCE);
                byte[] body = exchange.getRequestBody().readAllBytes();
                boolean poll = exchange.getRequestMethod().equals("GET");
                String signature = exchange.getRequestHeaders().getFirst(LinkAuthentication.SIGNATURE);
                if (!LinkAuthentication.verify(key, poll ? "poll" : "request", "lobby", nonce, body, signature)) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                if (poll && body.length == 0 && ConfigRequest.parse(nonce).settings().equals(ConfigRequest.revision(settings))) {
                    boolean unchanged = polls.incrementAndGet() == 1;
                    exchange.getResponseHeaders().set(LinkAuthentication.SIGNATURE, LinkAuthentication.sign(
                            key, unchanged ? "unchanged" : "report-required", "lobby", nonce, new byte[0]));
                    exchange.sendResponseHeaders(unchanged ? 304 : 409, -1);
                } else {
                    boolean resent = polls.get() >= 2 && body.length > 0 && BackendCompatibility.decode(body).equals(report);
                    byte[] payload = resent ? updated : settings;
                    exchange.getResponseHeaders().set(LinkAuthentication.SIGNATURE,
                            LinkAuthentication.sign(key, "response", "lobby", nonce, payload));
                    exchange.sendResponseHeaders(200, payload.length);
                    exchange.getResponseBody().write(payload);
                }
            }
        });
        server.start();
        try (var link = new BackendLink(Map.of("MOONBASE_PROXY_URL", "http://127.0.0.1:" + server.getAddress().getPort(),
                "MOONBASE_BACKEND_ID", "lobby", "MOONBASE_LINK_SECRET", secret), BackendSettings.UNAVAILABLE, MoonbaseLog.NONE)) {
            link.report(report);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(13);
            while (!link.settings().prefix().equals("second") && System.nanoTime() < deadline) {
                Thread.sleep(50);
            }
            assertEquals("second", link.settings().prefix());
            assertEquals(2, polls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void compatibilityListsContentAClientFromAnotherServerMayLack() throws Exception {
        var paper = new BackendCompatibility("paper", "26.1", Map.of());
        var create = new BackendCompatibility("neoforge", "26.1", Map.of("create", "6.0.1"));
        var newer = new BackendCompatibility("neoforge", "26.1", Map.of("create", "6.1.0", "ae2", "19"));
        assertEquals(Map.of(), paper.missingFrom(create));
        assertEquals(Map.of("create", "6.0.1"), create.missingFrom(paper));
        assertEquals(Map.of("create", "6.1.0", "ae2", "19"), newer.missingFrom(create));
        assertEquals(Map.of(), create.missingFrom(create));
        assertEquals(newer, BackendCompatibility.decode(newer.encode()));
        assertEquals("neoforge", BackendCompatibility.decode(newer.encode()).platform());
        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                () -> BackendCompatibility.decode("content.x=1".getBytes()));
    }

    @Test
    void explainsARejectedLinkAndReportsStandaloneMode() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(LinkAuthentication.CONFIG_PATH, exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(403, -1);
            }
        });
        server.start();
        var warned = new java.util.concurrent.LinkedBlockingQueue<String>();
        var info = new java.util.ArrayList<String>();
        try (var link = new BackendLink(Map.of(
                "MOONBASE_PROXY_URL", "http://127.0.0.1:" + server.getAddress().getPort(),
                "MOONBASE_BACKEND_ID", "lobby",
                "MOONBASE_LINK_SECRET", "local-config-test-secret-at-least-32-bytes"), BackendSettings.UNAVAILABLE,
                new MoonbaseLog(info::add, warned::add))) {
            String warning = warned.poll(10, TimeUnit.SECONDS);
            assertTrue(warning != null && warning.contains("HTTP 403") && warning.contains("MOONBASE_LINK_SECRET")
                    && warning.contains("\"lobby\"") && warning.contains("Utilities are unavailable"), warning);
            assertTrue(info.getFirst().contains("linking to Velocity"), info.toString());
        } finally {
            server.stop(0);
        }
        var standalone = new java.util.ArrayList<String>();
        try (var link = new BackendLink(Map.of(), BackendSettings.UNAVAILABLE, new MoonbaseLog(standalone::add, message -> {}))) {
            assertTrue(standalone.getFirst().contains("running standalone"), standalone.toString());
        }
    }

    @Test
    void explainsAClockRejectionFromItsSignedReply() throws Exception {
        String secret = "local-config-test-secret-at-least-32-bytes";
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(LinkAuthentication.CONFIG_PATH, exchange -> {
            try (exchange) {
                String nonce = exchange.getRequestHeaders().getFirst(LinkAuthentication.NONCE);
                byte[] clock = Long.toString(System.currentTimeMillis() + 60_000).getBytes();
                exchange.getResponseHeaders().set(LinkAuthentication.SIGNATURE,
                        LinkAuthentication.sign(LinkAuthentication.secret(secret), "stale", "lobby", nonce, clock));
                exchange.sendResponseHeaders(ConfigRequest.STALE, clock.length);
                exchange.getResponseBody().write(clock);
            }
        });
        server.start();
        var warned = new java.util.concurrent.LinkedBlockingQueue<String>();
        try (var link = new BackendLink(Map.of(
                "MOONBASE_PROXY_URL", "http://127.0.0.1:" + server.getAddress().getPort(),
                "MOONBASE_BACKEND_ID", "lobby",
                "MOONBASE_LINK_SECRET", secret), BackendSettings.UNAVAILABLE,
                new MoonbaseLog(message -> {}, warned::add))) {
            String warning = warned.poll(10, TimeUnit.SECONDS);
            assertTrue(warning != null && warning.contains("behind Velocity's") && warning.contains("NTP"), warning);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void carriesVanillaOverridesAndTreatsTeleportAsTp() throws Exception {
        var settings = new BackendSettings("", true, Map.of(), java.util.Set.of("tp", "gamemode"), dev.tkkr.moonbase.utility.UtilitySettings.DEFAULTS);
        var decoded = BackendSettings.decode(settings.encode());

        assertEquals(settings, decoded);
        assertTrue(decoded.overrides("teleport") && decoded.overrides("gamemode"));
        assertTrue(!decoded.overrides("give") && !BackendSettings.UNAVAILABLE.overrides("gamemode"));
        assertTrue(BackendSettings.decode(new BackendSettings("", true, Map.of()).encode()).vanillaOverrides().isEmpty());
    }

    @Test
    void carriesUtilitySettingsThroughTheLink() throws Exception {
        var values = new java.util.Properties();
        values.setProperty("disabled-commands", "near, tpa");
        values.setProperty("teleport.request-cooldown-seconds", "9");
        values.setProperty("teleport.delay-seconds", "3");
        values.setProperty("homes.limit.vip", "5");
        values.setProperty("item-blacklist", "bedrock,minecraft:barrier");
        values.setProperty("motd", "First <name>\nSecond");
        values.setProperty("teleport.safe-landing", "false");
        values.setProperty("teleport.safe-landing-radius", "7");
        values.setProperty("mail.max-messages", "20");
        values.setProperty("mail.max-per-sender", "4");
        values.setProperty("mail.expiry-days", "0");
        values.setProperty("mail.send-cooldown-seconds", "60");
        values.setProperty("playtime-top-page-size", "15");
        var utilities = dev.tkkr.moonbase.utility.UtilitySettings.read(values);
        var settings = new BackendSettings("", true, Map.of(), java.util.Set.of("tp"), utilities);

        var decoded = BackendSettings.decode(settings.encode());

        assertEquals(settings, decoded);
        assertEquals(java.util.List.of("First <name>", "Second"), decoded.utilities().motd());
        assertTrue(decoded.utilities().blacklisted("minecraft:bedrock") && decoded.utilities().blacklisted("minecraft:barrier"));
        assertTrue(!decoded.available("nearby") && !decoded.available("call") && decoded.available("home"));
        assertEquals(5, decoded.utilities().homes().limit(permission -> permission.equals("moonbase.homes.vip")));
        assertEquals(3, decoded.utilities().homes().limit(permission -> false));
        assertTrue(!decoded.utilities().teleport().safeLanding());
        assertEquals(7, decoded.utilities().teleport().safeLandingRadius());
        assertEquals(new dev.tkkr.moonbase.utility.UtilitySettings.Mail(20, 4, 0, 60), decoded.utilities().mail());
        assertEquals(15, decoded.utilities().playtimeTopPageSize());
    }

    @Test
    void rejectsUtilitySettingsOutsideTheirRange() {
        var values = new java.util.Properties();
        values.setProperty("prefix", "");
        values.setProperty("utilities-enabled", "true");
        values.setProperty("teleport.delay-seconds", "61");
        var bytes = new java.io.ByteArrayOutputStream();
        assertThrows(java.io.IOException.class, () -> {
            values.store(bytes, null);
            BackendSettings.decode(bytes.toByteArray());
        });
        values.setProperty("teleport.delay-seconds", "0");
        values.setProperty("teleport.safe-landing-radius", "17");
        assertThrows(java.io.IOException.class, () -> {
            bytes.reset();
            values.store(bytes, null);
            BackendSettings.decode(bytes.toByteArray());
        });
        values.remove("teleport.safe-landing-radius");
        values.setProperty("disabled-commands", "kill");
        assertThrows(java.io.IOException.class, () -> {
            bytes.reset();
            values.store(bytes, null);
            BackendSettings.decode(bytes.toByteArray());
        });
    }

    @Test
    void writesEveryUtilitySettingToANewStandaloneFile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
            throws Exception {
        var settings = dev.tkkr.moonbase.utility.UtilityDefaults.standalone(directory);
        String written = java.nio.file.Files.readString(directory.resolve("config.properties"));

        assertEquals(dev.tkkr.moonbase.utility.UtilitySettings.DEFAULTS, settings.utilities());
        assertTrue(written.contains("teleport.delay-seconds=0") && written.contains("motd=<gray>Welcome, <name>!</gray>")
                && written.contains("# Add homes.limit.<tier>=<count>") && written.contains("teleport.safe-landing=true")
                && written.contains("mail.expiry-days=30") && written.contains("announcements.enabled=false")
                && written.contains("# Scheduled announcements."), written);
        assertEquals(dev.tkkr.moonbase.utility.Announcements.DISABLED, settings.announcements());
        java.nio.file.Files.writeString(directory.resolve("config.properties"),
                written.replace("teleport.delay-seconds=0", "teleport.delay-seconds=4"));
        assertEquals(4, dev.tkkr.moonbase.utility.UtilityDefaults.standalone(directory).utilities().teleport().delaySeconds());
    }

    @Test
    void standaloneVanillaOverridesGainHelpOnlyWhenUnchanged(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
            throws Exception {
        var path = directory.resolve("config.properties");
        java.nio.file.Files.writeString(path, "vanilla-overrides=gamemode,give,time,weather,clear,xp,enchant,tp,list\n");
        assertTrue(dev.tkkr.moonbase.utility.UtilityDefaults.standalone(directory).overrides("help"));
        assertTrue(java.nio.file.Files.readString(path).contains("vanilla-overrides=gamemode,give,time,weather,clear,xp,"
                + "enchant,tp,list,help\n"));

        java.nio.file.Files.writeString(path, "vanilla-overrides=gamemode,tp\n");
        assertFalse(dev.tkkr.moonbase.utility.UtilityDefaults.standalone(directory).overrides("help"));
        assertTrue(java.nio.file.Files.readString(path).startsWith("vanilla-overrides=gamemode,tp\n"));
    }
}
