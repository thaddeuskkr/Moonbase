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
                "APOLUNE_LINK_SECRET", secret), BackendSettings.UNAVAILABLE, message -> {
                    if (message.equals("Apolune configuration link is connected")) {
                        connected.countDown();
                    }
                })) {
            assertTrue(connected.await(13, TimeUnit.SECONDS), "The link should retry without the first body finishing");
            assertEquals(configured, link.settings());
        } finally {
            releaseStalledBody.countDown();
            server.stop(0);
            executor.shutdownNow();
        }
    }
}
