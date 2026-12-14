package dev.tkkr.moonbase.velocity.link;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.link.BackendCompatibility;
import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.link.BackendSettings;
import dev.tkkr.moonbase.link.LinkAuthentication;
import dev.tkkr.moonbase.velocity.config.AppConfig;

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
    private final MoonbaseLog log;
    private final Set<String> linked = ConcurrentHashMap.newKeySet();
    /** The latest compatibility report from each backend, by lowercase server name. */
    private final Map<String, BackendCompatibility> compatibility = new ConcurrentHashMap<>();
    private volatile AppConfig config;

    public ConfigAuthority(ProxyServer proxy, AppConfig configuration, MoonbaseLog log) throws IOException {
        this.proxy = proxy;
        this.log = log;
        secret = LinkAuthentication.secret(System.getenv("MOONBASE_LINK_SECRET"));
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
        log.info("Moonbase backend link is listening on http://" + address + ". Set MOONBASE_PROXY_URL on each backend "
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
        return new BackendSettings(config.formats.responsePrefix, config.utilities.enabled, backendMessages,
                config.utilities.vanillaOverrides(server), config.utilities.settings(),
                dev.tkkr.moonbase.utility.Announcements.DISABLED, config.commandRestrictions.settings()).encode();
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
            // Backends POST their compatibility report. Older backends GET with no report.
            if (!"POST".equals(exchange.getRequestMethod()) && !"GET".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "POST, GET");
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            byte[] body = exchange.getRequestBody().readNBytes(BackendCompatibility.MAX_BYTES + 1);
            if (body.length > BackendCompatibility.MAX_BYTES) {
                exchange.sendResponseHeaders(413, -1);
                return;
            }
            String backend = exchange.getRequestHeaders().getFirst(LinkAuthentication.BACKEND);
            String nonce = exchange.getRequestHeaders().getFirst(LinkAuthentication.NONCE);
            String signature = exchange.getRequestHeaders().getFirst(LinkAuthentication.SIGNATURE);
            String remote = exchange.getRemoteAddress().getAddress().getHostAddress();
            String rejection = !LinkAuthentication.isBackendId(backend) || !validNonce(nonce)
                    ? "it sent a malformed request. Check that the backend runs the same Moonbase version"
                    : !LinkAuthentication.verify(secret, "request", backend, nonce, body, signature)
                    ? "its signature does not match. Check that MOONBASE_LINK_SECRET is identical on Velocity and the backend"
                    : proxy.getServer(backend).isEmpty()
                    ? "no server named \"" + backend + "\" exists in velocity.toml [servers]. Set MOONBASE_BACKEND_ID "
                    + "to the backend's server name"
                    : null;
            if (rejection != null) {
                String name = LinkAuthentication.isBackendId(backend) ? "\"" + backend + "\"" : "an unnamed backend";
                log.warnLimited("config-" + remote + "-" + backend, "Moonbase rejected a configuration request from "
                        + name + " at " + remote + " because " + rejection + ".");
                if (backend != null) {
                    linked.remove(backend);
                }
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            if (linked.add(backend)) {
                log.info("Moonbase backend \"" + backend + "\" linked from " + remote);
            }
            remember(backend, body);
            byte[] bytes = encode(config, backend);
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set(LinkAuthentication.SIGNATURE,
                    LinkAuthentication.sign(secret, "response", backend, nonce, bytes));
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private void remember(String backend, byte[] body) {
        String key = backend.toLowerCase(java.util.Locale.ROOT);
        if (body.length == 0) {
            compatibility.remove(key);
            return;
        }
        try {
            BackendCompatibility report = BackendCompatibility.decode(body);
            BackendCompatibility previous = compatibility.put(key, report);
            if (!report.equals(previous)) {
                log.info("Moonbase backend \"" + backend + "\" runs " + report.platform() + " "
                        + report.minecraftVersion() + (report.content().isEmpty() ? " with no modded content"
                        : " with modded content from " + String.join(", ", report.content().keySet())));
            }
        } catch (IOException | RuntimeException malformed) {
            compatibility.remove(key);
            log.warnLimited("compatibility-" + backend, "Moonbase could not read the compatibility report from \""
                    + backend + "\": " + malformed.getMessage() + ". Teleports to it are refused until it sends a valid one.");
        }
    }

    /**
     * Returns the latest compatibility report from {@code server}, or null when it has not sent one, such as when it
     * is not linked, still starting, or runs an older Moonbase.
     */
    public BackendCompatibility compatibility(String server) {
        return compatibility.get(server.toLowerCase(java.util.Locale.ROOT));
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
