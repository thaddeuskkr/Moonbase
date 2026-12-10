package dev.tkkr.apolune.velocity.link;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.apolune.link.ApoluneLog;
import dev.tkkr.apolune.link.BackendSettings;
import dev.tkkr.apolune.link.LinkAuthentication;
import dev.tkkr.apolune.velocity.config.AppConfig;

import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
    private final ApoluneLog log;
    private final Set<String> linked = ConcurrentHashMap.newKeySet();
    private volatile AppConfig config;

    public ConfigAuthority(ProxyServer proxy, AppConfig configuration, ApoluneLog log) throws IOException {
        this.proxy = proxy;
        this.log = log;
        secret = LinkAuthentication.secret(System.getenv("APOLUNE_LINK_SECRET"));
        encode(configuration, "");
        config = configuration;
        String address = configuration.backendLink.bindHost + ":" + configuration.backendLink.port;
        try {
            server = HttpServer.create(new InetSocketAddress(configuration.backendLink.bindHost,
                    configuration.backendLink.port), 32);
        } catch (BindException taken) {
            throw new IOException("Could not open the backend link on " + address
                    + ". Another process may be using the port, or bind-host is not an address of this machine", taken);
        }
        executor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        server.createContext(LinkAuthentication.CONFIG_PATH, this::serve);
        server.start();
        log.info("Apolune backend link is listening on http://" + address + ". Set APOLUNE_PROXY_URL on each backend "
                + "to an address that reaches it.");
        if (configuration.backendLink.bindHost.startsWith("127.") || configuration.backendLink.bindHost.equals("localhost")) {
            log.info("The backend link only accepts connections from this machine. Change backend-link.bind-host "
                    + "if backends run on another host or in a separate container.");
        }
    }

    /** Encodes the settings for {@code server}, whose vanilla overrides may differ from the network default. */
    public static byte[] encode(AppConfig config, String server) throws IOException {
        Map<String, String> backendMessages = new LinkedHashMap<>();
        config.messages.templates().forEach((key, value) -> {
            if (key.startsWith("backend.")) {
                backendMessages.put(key.substring("backend.".length()), value);
            }
        });
        return new BackendSettings(config.formats.responsePrefix, config.utilities.enabled,
                config.utilities.teleportRequestTimeoutSeconds, backendMessages,
                config.utilities.vanillaOverrides(server)).encode();
    }

    public void update(AppConfig replacement) {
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
            String remote = exchange.getRemoteAddress().getAddress().getHostAddress();
            String rejection = !LinkAuthentication.isBackendId(backend) || !validNonce(nonce)
                    ? "it sent a malformed request. Check that the backend runs the same Apolune version"
                    : !LinkAuthentication.verify(secret, "request", backend, nonce, new byte[0], signature)
                    ? "its signature does not match. Check that APOLUNE_LINK_SECRET is identical on Velocity and the backend"
                    : proxy.getServer(backend).isEmpty()
                    ? "no server named \"" + backend + "\" exists in velocity.toml [servers]. Set APOLUNE_BACKEND_ID "
                    + "to the backend's server name"
                    : null;
            if (rejection != null) {
                String name = LinkAuthentication.isBackendId(backend) ? "\"" + backend + "\"" : "an unnamed backend";
                log.warnLimited("config-" + remote + "-" + backend, "Apolune rejected a configuration request from "
                        + name + " at " + remote + " because " + rejection + ".");
                if (backend != null) {
                    linked.remove(backend);
                }
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            if (linked.add(backend)) {
                log.info("Apolune backend \"" + backend + "\" linked from " + remote);
            }
            byte[] bytes = encode(config, backend);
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
