package dev.tkkr.apolune.link;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendLinkTest {
    @Test
    void retriesAnUpdateAfterTheFirstResponseBodyStalls() throws Exception {
        String secret = "local-config-test-secret-at-least-32-bytes";
        var configured = new BackendSettings("[network]", true, 30, Map.of("hello", "Welcome"));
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
                "APOLUNE_PROXY_URL", "http://127.0.0.1:" + server.getAddress().getPort(),
                "APOLUNE_BACKEND_ID", "lobby",
                "APOLUNE_LINK_SECRET", secret), BackendSettings.UNAVAILABLE, new ApoluneLog(message -> {
                    if (message.startsWith("Apolune configuration link is connected")) {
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
                "APOLUNE_PROXY_URL", "http://127.0.0.1:" + server.getAddress().getPort(),
                "APOLUNE_BACKEND_ID", "lobby",
                "APOLUNE_LINK_SECRET", "local-config-test-secret-at-least-32-bytes"), BackendSettings.UNAVAILABLE,
                new ApoluneLog(info::add, warned::add))) {
            String warning = warned.poll(10, TimeUnit.SECONDS);
            assertTrue(warning != null && warning.contains("HTTP 403") && warning.contains("APOLUNE_LINK_SECRET")
                    && warning.contains("\"lobby\"") && warning.contains("Utilities are unavailable"), warning);
            assertTrue(info.getFirst().contains("linking to Velocity"), info.toString());
        } finally {
            server.stop(0);
        }
        var standalone = new java.util.ArrayList<String>();
        try (var link = new BackendLink(Map.of(), BackendSettings.UNAVAILABLE, new ApoluneLog(standalone::add, message -> {}))) {
            assertTrue(standalone.getFirst().contains("running standalone"), standalone.toString());
        }
    }

    @Test
    void carriesVanillaOverridesAndTreatsTeleportAsTp() throws Exception {
        var settings = new BackendSettings("", true, 60, Map.of(), java.util.Set.of("tp", "gamemode"));
        var decoded = BackendSettings.decode(settings.encode());

        assertEquals(settings, decoded);
        assertTrue(decoded.overrides("teleport") && decoded.overrides("gamemode"));
        assertTrue(!decoded.overrides("give") && !BackendSettings.UNAVAILABLE.overrides("gamemode"));
        assertTrue(BackendSettings.decode(new BackendSettings("", true, 60, Map.of()).encode()).vanillaOverrides().isEmpty());
    }
}
