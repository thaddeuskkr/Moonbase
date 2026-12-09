package dev.tkkr.apolune.velocity.link;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.apolune.link.BackendSettings;
import dev.tkkr.apolune.link.LinkAuthentication;
import dev.tkkr.apolune.velocity.config.AppConfig;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ConfigAuthority implements AutoCloseable {
    private final HttpServer server;
    private final ExecutorService executor;
    private final ProxyServer proxy;
    private final byte[] secret;
    private volatile byte[] config;

    public ConfigAuthority(ProxyServer proxy, AppConfig configuration) throws IOException {
        this.proxy = proxy;
        secret = LinkAuthentication.secret(System.getenv("APOLUNE_LINK_SECRET"));
        config = encode(configuration);
        server = HttpServer.create(new InetSocketAddress(configuration.backendLink.bindHost,
                configuration.backendLink.port), 32);
        executor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        server.createContext(LinkAuthentication.CONFIG_PATH, this::serve);
        server.start();
    }

    public static byte[] encode(AppConfig config) throws IOException {
        Map<String, String> backendMessages = new LinkedHashMap<>();
        config.messages.templates().forEach((key, value) -> {
            if (key.startsWith("backend.")) {
                backendMessages.put(key.substring("backend.".length()), value);
            }
        });
        return new BackendSettings(config.formats.responsePrefix, config.utilities.enabled,
                config.utilities.teleportRequestTimeoutSeconds, backendMessages).encode();
    }

    public void update(byte[] replacement) {
        config = replacement;
    }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!LinkAuthentication.CONFIG_PATH.equals(exchange.getRequestURI().getRawPath())
                    || exchange.getRequestURI().getRawQuery() != null) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "GET");
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            String backend = exchange.getRequestHeaders().getFirst(LinkAuthentication.BACKEND);
            String nonce = exchange.getRequestHeaders().getFirst(LinkAuthentication.NONCE);
            String signature = exchange.getRequestHeaders().getFirst(LinkAuthentication.SIGNATURE);
            if (!LinkAuthentication.isBackendId(backend) || !validNonce(nonce)
                    || !LinkAuthentication.verify(secret, "request", backend, nonce, new byte[0], signature)
                    || proxy.getServer(backend).isEmpty()) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            byte[] bytes = config;
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set(LinkAuthentication.SIGNATURE,
                    LinkAuthentication.sign(secret, "response", backend, nonce, bytes));
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private static boolean validNonce(String value) {
        if (value == null || value.length() != 36) {
            return false;
        }
        try {
            return UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
