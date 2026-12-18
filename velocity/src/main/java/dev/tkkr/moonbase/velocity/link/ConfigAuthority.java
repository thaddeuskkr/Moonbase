package dev.tkkr.moonbase.velocity.link;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.link.BackendCompatibility;
import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.link.BackendSettings;
import dev.tkkr.moonbase.link.LinkAuthentication;
import dev.tkkr.moonbase.link.ConfigRequest;
import dev.tkkr.moonbase.velocity.config.AppConfig;

import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.util.concurrent.ConcurrentHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ConfigAuthority implements AutoCloseable {
    private static final long STALE_SECONDS = 15;
    private final java.util.function.LongSupplier clock;
    private final HttpServer server;
    private final ExecutorService executor;
    private final ProxyServer proxy;
    private final byte[] secret;
    private final MoonbaseLog log;
    /** The latest compatibility report from each backend, by lowercase server name. */
    private final Map<String, BackendCompatibility> compatibility = new ConcurrentHashMap<>();
    private record Encoded(byte[] bytes, String revision) {
        Encoded(byte[] bytes) {
            this(bytes, ConfigRequest.revision(bytes));
        }
    }

    private static final class Peer {
        private final Map<UUID, Long> accepted = new java.util.HashMap<>();
        private String report;
        private volatile Contact contact;

        /**
         * Accepts each request ID once while its timestamp is inside the clock window. Remembering the IDs until
         * they leave the window blocks replay, so request order does not matter and a backend clock may step back.
         */
        boolean accept(ConfigRequest request, long now) {
            accepted.values().removeIf(expiry -> expiry < now);
            long sent = request.timestamp();
            return sent >= now - ConfigRequest.MAX_SKEW && sent <= now + ConfigRequest.MAX_SKEW
                    && accepted.size() < 256
                    && accepted.putIfAbsent(request.id(), sent + ConfigRequest.MAX_SKEW) == null;
        }
    }

    private final Map<String, Peer> peers = new ConcurrentHashMap<>();
    private final Map<String, Encoded> cache = new java.util.HashMap<>();
    private AppConfig config;

    public ConfigAuthority(ProxyServer proxy, AppConfig configuration, MoonbaseLog log) throws IOException {
        this(proxy, configuration, log, LinkAuthentication.secret(System.getenv("MOONBASE_LINK_SECRET")));
    }

    ConfigAuthority(ProxyServer proxy, AppConfig configuration, MoonbaseLog log, byte[] secret) throws IOException {
        this(proxy, configuration, log, secret, System::currentTimeMillis);
    }

    ConfigAuthority(ProxyServer proxy, AppConfig configuration, MoonbaseLog log, byte[] secret,
                    java.util.function.LongSupplier clock) throws IOException {
        this.clock = clock;
        this.proxy = proxy;
        this.log = log;
        this.secret = secret;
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
                dev.tkkr.moonbase.utility.Announcements.DISABLED, config.commandRestrictions.settings(),
                dev.tkkr.moonbase.utility.CommandAliases.NONE, config.discord.relayDeaths(server),
                config.discord.relayAdvancements(server)).encode();
    }

    public synchronized void update(AppConfig replacement) {
        config = replacement;
        cache.clear();
    }

    private synchronized Encoded settings(String backend) throws IOException {
        String key = backend.toLowerCase(java.util.Locale.ROOT);
        Encoded current = cache.get(key);
        if (current == null) {
            current = new Encoded(encode(config, backend));
            cache.put(key, current);
        }
        return current;
    }

    private record Contact(long time, String revision) {
        long secondsAgo(long now) {
            return Math.max(0, now - time) / 1000;
        }
    }

    /** Only authenticated polls are evidence of a live link. A response is not a settings acknowledgement. */
    public record Health(BackendCompatibility report, long secondsAgo, boolean current) {
        public boolean stale() {
            return secondsAgo > STALE_SECONDS;
        }
    }

    public Health health(String server) {
        Peer peer = peers.get(server.toLowerCase(java.util.Locale.ROOT));
        Contact contact = peer == null ? null : peer.contact;
        if (contact == null) {
            return null;
        }
        Encoded expected;
        synchronized (this) {
            expected = cache.get(server.toLowerCase(java.util.Locale.ROOT));
        }
        return new Health(compatibility.get(server.toLowerCase(java.util.Locale.ROOT)), contact.secondsAgo(clock.getAsLong()),
                expected != null && expected.revision().equals(contact.revision()));
    }

    int port() {
        return server.getAddress().getPort();
    }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!LinkAuthentication.CONFIG_PATH.equals(exchange.getRequestURI().getRawPath())
                    || exchange.getRequestURI().getRawQuery() != null) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            boolean poll = "GET".equals(exchange.getRequestMethod());
            if (!"POST".equals(exchange.getRequestMethod()) && !poll) {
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
            ConfigRequest request = ConfigRequest.parse(nonce);
            String signature = exchange.getRequestHeaders().getFirst(LinkAuthentication.SIGNATURE);
            String remote = exchange.getRemoteAddress().getAddress().getHostAddress();
            String rejection = !LinkAuthentication.isBackendId(backend) || request == null || (poll && body.length != 0)
                    || (!poll && !request.report().equals(ConfigRequest.revision(body)))
                    ? "it sent a malformed request. Check that the backend runs the same Moonbase version"
                    : !LinkAuthentication.verify(secret, poll ? "poll" : "request", backend, nonce, body, signature)
                    ? "its signature does not match. Check that MOONBASE_LINK_SECRET is identical on Velocity and the backend"
                    : proxy.getServer(backend).isEmpty()
                    ? "no server named \"" + backend + "\" exists in velocity.toml [servers]. Set MOONBASE_BACKEND_ID "
                    + "to the backend's server name"
                    : null;
            if (rejection != null) {
                String name = LinkAuthentication.isBackendId(backend) ? "\"" + backend + "\"" : "an unnamed backend";
                log.warnLimited("config-" + remote, "Moonbase rejected a configuration request from "
                        + name + " at " + remote + " because " + rejection + ".");
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            String key = backend.toLowerCase(java.util.Locale.ROOT);
            Peer peer = peers.computeIfAbsent(key, ignored -> new Peer());
            Encoded current;
            synchronized (peer) {
                long now = clock.getAsLong();
                if (!peer.accept(request, now)) {
                    log.warnLimited("config-replay-" + key, "Moonbase rejected a repeated or stale configuration "
                            + "request from " + backend + ", sent " + (request.timestamp() - now) + " ms from this "
                            + "proxy's clock. Keep the proxy and backend clocks within "
                            + ConfigRequest.MAX_SKEW / 1000 + " seconds, and give each backend its own server name.");
                    reply(exchange, backend, nonce, ConfigRequest.STALE, "stale",
                            Long.toString(now).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    return;
                }
                if (poll && !request.report().equals(peer.report)) {
                    reply(exchange, backend, nonce, 409, "report-required", new byte[0]);
                    return;
                }
                if (peer.report == null) {
                    log.info("Moonbase backend \"" + backend + "\" linked from " + remote);
                }
                if (!poll) {
                    remember(backend, body);
                    peer.report = request.report();
                }
                current = settings(backend);
                peer.contact = new Contact(now, request.settings());
            }
            if (poll && current.revision().equals(request.settings())) {
                reply(exchange, backend, nonce, 304, "unchanged", new byte[0]);
            } else {
                reply(exchange, backend, nonce, 200, "response", current.bytes());
            }
        }
    }

    private void reply(HttpExchange exchange, String backend, String nonce, int status, String direction, byte[] bytes)
            throws IOException {
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set(LinkAuthentication.SIGNATURE,
                LinkAuthentication.sign(secret, direction, backend, nonce, bytes));
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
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

    /** Any authenticated link request takes precedence, even before a report or after polling stops. */
    public synchronized boolean limbo(String server) {
        String key = server.toLowerCase(java.util.Locale.ROOT);
        return config.backendLink.limboServers.contains(key) && !peers.containsKey(key);
    }

    /** Current connections still need visibility and preference updates if HTTP polling is delayed. */
    boolean reported(String server) {
        return compatibility.containsKey(server.toLowerCase(java.util.Locale.ROOT));
    }

    /** Cross-server transfers require a fresh authenticated report. */
    public BackendCompatibility compatibility(String server) {
        String key = server.toLowerCase(java.util.Locale.ROOT);
        Peer peer = peers.get(key);
        Contact contact = peer == null ? null : peer.contact;
        return contact == null || contact.secondsAgo(clock.getAsLong()) > STALE_SECONDS ? null : compatibility.get(key);
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
