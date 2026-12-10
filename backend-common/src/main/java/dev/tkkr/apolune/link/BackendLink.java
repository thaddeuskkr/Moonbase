package dev.tkkr.apolune.link;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class BackendLink implements AutoCloseable {
    private record Snapshot(BackendSettings settings, long fetchedAtNanos) {
    }

    private final boolean networked;
    private final HttpClient client;
    private final ScheduledExecutorService executor;
    private volatile Snapshot snapshot;

    public static BackendLink start(BackendSettings standalone, Consumer<String> logger) {
        return new BackendLink(System.getenv(), standalone, logger);
    }

    BackendLink(Map<String, String> env, BackendSettings standalone, Consumer<String> logger) {
        String value = env.get("APOLUNE_PROXY_URL");
        networked = value != null && !value.isBlank();
        snapshot = new Snapshot(networked ? BackendSettings.UNAVAILABLE : standalone, System.nanoTime());
        if (!networked) {
            client = null;
            executor = null;
            return;
        }

        URI origin = URI.create(value);
        if (origin.getHost() == null || origin.getUserInfo() != null || origin.getQuery() != null
                || origin.getFragment() != null || (!"http".equals(origin.getScheme()) && !"https".equals(origin.getScheme()))
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath()))) {
            throw new IllegalArgumentException("APOLUNE_PROXY_URL must be an HTTP or HTTPS origin");
        }
        String backend = env.get("APOLUNE_BACKEND_ID");
        if (!LinkAuthentication.isBackendId(backend)) {
            throw new IllegalArgumentException("Set APOLUNE_BACKEND_ID to the backend's Velocity server name");
        }
        byte[] secret = LinkAuthentication.secret(env.get("APOLUNE_LINK_SECRET"));
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("apolune-config").factory());
        URI endpoint = origin.resolve(LinkAuthentication.CONFIG_PATH);
        executor.scheduleWithFixedDelay(new Runnable() {
            private String previousFailure;

            @Override
            public void run() {
                try {
                    snapshot = new Snapshot(fetch(endpoint, backend, secret), System.nanoTime());
                    if (previousFailure != null) {
                        logger.accept("Apolune configuration link is connected");
                    }
                    previousFailure = null;
                } catch (IOException | RuntimeException error) {
                    if (!java.util.Objects.equals(error.getMessage(), previousFailure)) {
                        previousFailure = error.getMessage();
                        logger.accept("Apolune configuration link: " + previousFailure);
                    }
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                }
            }
        }, 0, 3, TimeUnit.SECONDS);
    }

    public static boolean configured() {
        String origin = System.getenv("APOLUNE_PROXY_URL");
        return origin != null && !origin.isBlank();
    }

    public boolean networked() {
        return networked;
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
        String nonce = UUID.randomUUID().toString();
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
                .header(LinkAuthentication.BACKEND, backend)
                .header(LinkAuthentication.NONCE, nonce)
                .header(LinkAuthentication.SIGNATURE,
                        LinkAuthentication.sign(secret, "request", backend, nonce, new byte[0]))
                .GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() != 200) {
                throw new IOException("Velocity returned HTTP " + response.statusCode());
            }
            byte[] payload = body.readNBytes(BackendSettings.MAX_BYTES + 1);
            if (payload.length > BackendSettings.MAX_BYTES || !LinkAuthentication.verify(secret, "response", backend,
                    nonce, payload, response.headers().firstValue(LinkAuthentication.SIGNATURE).orElse(null))) {
                throw new IOException("Velocity returned an invalid configuration signature");
            }
            return BackendSettings.decode(payload);
        }
    }

    @Override
    public void close() {
        if (executor != null) {
            executor.shutdownNow();
            client.shutdownNow();
        }
    }
}
