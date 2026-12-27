package dev.tkkr.moonbase.link;

import dev.tkkr.moonbase.utility.PauseMenuCache;
import dev.tkkr.moonbase.utility.UtilityDefaults;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class BackendLink implements AutoCloseable {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final HttpResponse.BodyHandler<byte[]> CONFIG_BODY = HttpResponse.BodyHandlers.limiting(
            HttpResponse.BodyHandlers.ofByteArray(), BackendSettings.MAX_BYTES);

    private record Snapshot(BackendSettings settings, long fetchedAtNanos) {
    }

    private final boolean networked;
    private final HttpClient client;
    private final ScheduledExecutorService executor;
    private volatile Snapshot snapshot;
    private final java.util.concurrent.CountDownLatch firstPoll = new java.util.concurrent.CountDownLatch(1);

    /** A bounded wait for early data pack discovery, before gameplay starts. */
    public BackendSettings initialSettings() {
        try {
            if (networked) firstPoll.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return settings();
    }
    private record Report(byte[] bytes, String revision) {
        Report(byte[] bytes) {
            this(bytes, ConfigRequest.revision(bytes));
        }
    }

    private volatile Report compatibility = new Report(new byte[0]);
    // Only the single polling worker accesses these.
    private String acknowledgedReport;
    private String settingsRevision = "";

    public static BackendLink start(Path directory, MoonbaseLog log) throws IOException {
        return new BackendLink(System.getenv(), UtilityDefaults.standalone(directory), log, directory);
    }

    public static BackendLink start(BackendSettings standalone, MoonbaseLog log) {
        return new BackendLink(System.getenv(), standalone, log);
    }

    BackendLink(Map<String, String> env, BackendSettings standalone, MoonbaseLog log) {
        this(env, standalone, log, null);
    }

    BackendLink(Map<String, String> env, BackendSettings standalone, MoonbaseLog log, Path directory) {
        String value = env.get("MOONBASE_PROXY_URL");
        networked = value != null && !value.isBlank();
        snapshot = new Snapshot(networked ? BackendSettings.UNAVAILABLE : standalone, System.nanoTime());
        if (!networked) {
            client = null;
            executor = null;
            log.info("Moonbase is running standalone with its local config.yml and messages.yml. Set MOONBASE_PROXY_URL, "
                    + "MOONBASE_BACKEND_ID, and MOONBASE_LINK_SECRET to link this server to Velocity.");
            return;
        }

        URI origin = URI.create(value);
        if (origin.getHost() == null || origin.getUserInfo() != null || origin.getQuery() != null
                || origin.getFragment() != null || (!"http".equals(origin.getScheme()) && !"https".equals(origin.getScheme()))
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath()))) {
            throw new IllegalArgumentException("MOONBASE_PROXY_URL must be an HTTP or HTTPS origin");
        }
        String backend = env.get("MOONBASE_BACKEND_ID");
        if (!LinkAuthentication.isBackendId(backend)) {
            throw new IllegalArgumentException("Set MOONBASE_BACKEND_ID to the backend's Velocity server name");
        }
        byte[] secret = LinkAuthentication.secret(env.get("MOONBASE_LINK_SECRET"));
        var menuCache = directory == null ? null : new PauseMenuCache(directory, backend, log);
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("moonbase-config").factory());
        URI endpoint = origin.resolve(LinkAuthentication.CONFIG_PATH);
        log.info("Moonbase is linking to Velocity at " + origin + " as backend \"" + backend + "\"");
        executor.scheduleWithFixedDelay(new Runnable() {
            private boolean connected;
            private boolean everConnected;
            private Boolean utilities;
            private String previousFailure;
            private long failingSince;

            @Override
            public void run() {
                try {
                    BackendSettings fetched = fetch(endpoint, backend, secret);
                    snapshot = new Snapshot(fetched, System.nanoTime());
                    if (menuCache != null) menuCache.remember(fetched);
                    if (!connected) {
                        log.info(previousFailure == null ? "Moonbase configuration link is connected"
                                : "Moonbase configuration link is connected after "
                                + Duration.ofNanos(System.nanoTime() - failingSince).toSeconds() + " seconds");
                    }
                    if (!Boolean.valueOf(fetched.utilitiesEnabled()).equals(utilities)) {
                        if (fetched.utilitiesEnabled()) {
                            log.info("Moonbase utilities are enabled by Velocity");
                        } else {
                            log.warn("Moonbase utilities are disabled by Velocity. Set utilities.enabled to true in "
                                    + "Velocity's config.yml to use them on this server.");
                        }
                        utilities = fetched.utilitiesEnabled();
                    }
                    connected = true;
                    everConnected = true;
                    previousFailure = null;
                } catch (IOException | RuntimeException error) {
                    String failure = error.getMessage() != null && !error.getMessage().isBlank() ? error.getMessage()
                            : error.getClass().getSimpleName() + " while contacting " + endpoint
                            + ". Check MOONBASE_PROXY_URL and Velocity's backend-link bind-host and port";
                    if (previousFailure == null) {
                        failingSince = System.nanoTime();
                    }
                    if (connected) {
                        log.warn("Moonbase configuration link was lost. Utilities stay available for 60 seconds "
                                + "using the last configuration.");
                        connected = false;
                    }
                    if (!java.util.Objects.equals(failure, previousFailure)) {
                        previousFailure = failure;
                        log.warn("Moonbase configuration link: " + failure + (everConnected
                                ? ". Retrying every 3 seconds."
                                : ". Utilities are unavailable until Velocity answers; retrying every 3 seconds."));
                    }
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                } finally {
                    firstPoll.countDown();
                }
            }
        }, 0, 3, TimeUnit.SECONDS);
    }

    public static boolean configured() {
        String origin = System.getenv("MOONBASE_PROXY_URL");
        return origin != null && !origin.isBlank();
    }

    public boolean networked() {
        return networked;
    }

    /**
     * Reports what a client needs to join this server. Velocity uses it to refuse teleports here that a player's
     * client could not complete. The next poll sends the report if it has changed.
     */
    public void report(BackendCompatibility report) throws IOException {
        compatibility = new Report(report.encode());
    }

    /** A missing or expired snapshot must not reveal a vanished arrival. */
    public boolean holdsArrivals() {
        BackendSettings current = settings();
        return networked && (current == BackendSettings.UNAVAILABLE || current.utilitiesEnabled());
    }

    public BackendSettings settings() {
        Snapshot current = snapshot;
        if (networked && System.nanoTime() - current.fetchedAtNanos() > TimeUnit.SECONDS.toNanos(60)) {
            return BackendSettings.UNAVAILABLE;
        }
        return current.settings();
    }

    public void reloadStandalone(BackendSettings settings) {
        if (networked) {
            throw new IllegalStateException("Linked configuration is managed by Velocity");
        }
        snapshot = new Snapshot(settings, System.nanoTime());
    }

    private BackendSettings fetch(URI endpoint, String backend, byte[] secret)
            throws IOException, InterruptedException {
        Report report = compatibility;
        boolean poll = report.revision().equals(acknowledgedReport);
        var sent = new ConfigRequest(System.currentTimeMillis(), UUID.randomUUID(), settingsRevision,
                report.revision());
        String nonce = sent.nonce();
        byte[] body = poll ? new byte[0] : report.bytes();
        var builder = HttpRequest.newBuilder(endpoint).timeout(REQUEST_TIMEOUT)
                .header(LinkAuthentication.BACKEND, backend)
                .header(LinkAuthentication.NONCE, nonce)
                .header(LinkAuthentication.SIGNATURE,
                        LinkAuthentication.sign(secret, poll ? "poll" : "request", backend, nonce, body));
        var request = (poll ? builder.GET() : builder.POST(HttpRequest.BodyPublishers.ofByteArray(body))).build();
        var pending = client.sendAsync(request, CONFIG_BODY);
        HttpResponse<byte[]> response;
        try {
            response = pending.get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            pending.cancel(true);
            throw new HttpTimeoutException("Velocity configuration response timed out");
        } catch (InterruptedException stopped) {
            pending.cancel(true);
            throw stopped;
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof IOException error) {
                throw error;
            }
            throw new IOException("Unable to read the Velocity configuration response", failed.getCause());
        }
        if (response.statusCode() == 403) {
            throw new IOException("Velocity rejected this backend (HTTP 403). Check that MOONBASE_LINK_SECRET matches "
                    + "Velocity and MOONBASE_BACKEND_ID is \"" + backend + "\", a server name in Velocity's [servers]");
        }
        if (response.statusCode() == ConfigRequest.STALE) {
            throw stale(secret, backend, nonce, sent.timestamp(), response);
        }
        if (poll && (response.statusCode() == 304 || response.statusCode() == 409)) {
            String direction = response.statusCode() == 304 ? "unchanged" : "report-required";
            if (!LinkAuthentication.verify(secret, direction, backend, nonce, new byte[0],
                    response.headers().firstValue(LinkAuthentication.SIGNATURE).orElse(null))) {
                throw new IOException("Velocity returned an invalid configuration signature");
            }
            if (response.statusCode() == 304) {
                return snapshot.settings();
            }
            // Velocity restarted or lost the report. A full POST cannot trigger another retry here.
            acknowledgedReport = null;
            return fetch(endpoint, backend, secret);
        }
        if (response.statusCode() != 200) {
            throw new IOException("Velocity returned HTTP " + response.statusCode());
        }
        byte[] payload = response.body();
        if (!LinkAuthentication.verify(secret, "response", backend, nonce, payload,
                response.headers().firstValue(LinkAuthentication.SIGNATURE).orElse(null))) {
            throw new IOException("Velocity returned an invalid configuration signature");
        }
        BackendSettings decoded = BackendSettings.decode(payload);
        settingsRevision = ConfigRequest.revision(payload);
        acknowledgedReport = report.revision();
        return decoded;
    }

    private static IOException stale(byte[] secret, String backend, String nonce, long sent,
                                     HttpResponse<byte[]> response) {
        byte[] payload = response.body() == null ? new byte[0] : response.body();
        long velocity;
        try {
            velocity = Long.parseLong(new String(payload, java.nio.charset.StandardCharsets.US_ASCII));
        } catch (NumberFormatException malformed) {
            return new IOException("Velocity returned an invalid configuration signature");
        }
        if (!LinkAuthentication.verify(secret, "stale", backend, nonce, payload,
                response.headers().firstValue(LinkAuthentication.SIGNATURE).orElse(null))) {
            return new IOException("Velocity returned an invalid configuration signature");
        }
        long skew = sent - velocity;
        if (Math.abs(skew) > ConfigRequest.MAX_SKEW) {
            // Keep the text stable so the link logs it once rather than on every poll.
            return new IOException("Velocity refused a configuration request because this server's clock is more "
                    + "than " + ConfigRequest.MAX_SKEW / 1000 + " seconds " + (skew > 0 ? "ahead of" : "behind")
                    + " Velocity's. Synchronize the clocks, for example with NTP");
        }
        return new IOException("Velocity refused a repeated configuration request. Check that no other server uses "
                + "MOONBASE_BACKEND_ID \"" + backend + "\"");
    }

    @Override
    public void close() {
        if (executor != null) {
            executor.shutdownNow();
            client.shutdownNow();
        }
    }
}
