package dev.tkkr.moonbase.velocity.discord;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.velocity.config.DiscordSettings;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class DiscordWebhook implements AutoCloseable {
    private static final Pattern PLACEHOLDER = Pattern.compile("<(name|server|channel|message|target_server)>");
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ArrayBlockingQueue<Post> queue = new ArrayBlockingQueue<>(256);
    private final Thread worker;
    private final Logger logger;
    private final String route;
    private final URI endpoint;
    private volatile boolean closed;

    private record Post(String username, String avatar, String content, List<String> mentions) {}

    DiscordWebhook(String route, URI endpoint, Logger logger) {
        this.route = route;
        this.endpoint = endpoint;
        this.logger = logger;
        worker = Thread.ofVirtual().name("moonbase-discord-webhook-" + route).start(this::drain);
    }

    void offer(ApprovedMessage message, boolean online, DiscordSettings settings) {
        String avatar = online && message.senderId().version() == 4
                ? settings.avatarUrl.replace("{uuid}", message.senderId().toString())
                : settings.fallbackAvatarUrl;
        var format = settings.webhookFormat(message.channelId());
        String username = render(format.username(), message, 80);
        String text = render(format.message(), message, 2000);
        enqueue(new Post(username, avatar, text, List.copyOf(settings.chatAllowedMentions)));
    }

    void presence(ApprovedMessage message, String username, String text) {
        enqueue(new Post(render(username, message, 80), null, render(text, message, 2000), List.of()));
    }

    void notice(String player, String server, String message, String format, DiscordSettings settings) {
        enqueue(new Post(render(settings.presenceUsernameFormat, player, server, "", message, 80, ""), null,
                render(format, player, server, "", message, 2000, ""), List.of()));
    }

    void death(String victim, String server, String message, DiscordSettings settings) {
        enqueue(new Post(render(settings.deathUsernameFormat, victim, server, "", message, 80, ""), null,
                render(settings.deathMessageFormat, victim, server, "", message, 2000, ""), List.of()));
    }

    void broadcast(ApprovedMessage message, DiscordSettings settings, String targets) {
        String username = targets.isEmpty() ? settings.broadcastUsernameFormat : settings.serverBroadcastUsernameFormat;
        String template = targets.isEmpty() ? settings.broadcastMessageFormat : settings.serverBroadcastMessageFormat;
        enqueue(new Post(render(username, message, 80, targets), null,
                render(template, message, 2000, targets), List.of()));
    }

    private void enqueue(Post post) {
        if (!closed && !queue.offer(post)) {
            logger.warn("Discord webhook {} queue full, dropping a chat message", route);
        }
    }

    // Replace once so player text containing placeholders, dollar signs or backslashes stays literal.
    static String render(String template, ApprovedMessage message, int limit) {
        return render(template, message, limit, "");
    }

    private static String render(String template, ApprovedMessage message, int limit, String targets) {
        return render(template, message.senderName(), message.senderServerId(), message.routeDisplayName(),
                message.content(), limit, targets);
    }

    private static String render(String template, String name, String server, String channel, String content,
                                 int limit, String targets) {
        String result = PLACEHOLDER.matcher(template).replaceAll(match -> Matcher.quoteReplacement(
                switch (match.group(1)) {
                    case "name" -> name;
                    case "target_server" -> targets;
                    case "server" -> server;
                    case "channel" -> channel;
                    case "message" -> content;
                    default -> throw new IllegalStateException("Unknown webhook placeholder");
                }));
        if (result.length() <= limit) {
            return result;
        }
        int end = limit - 1;
        return result.substring(0, Character.isHighSurrogate(result.charAt(end - 1)) ? end - 1 : end) + "…";
    }

    private void drain() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        try {
            while (!closed) {
                try {
                    send(client, queue.take());
                } catch (IOException | RuntimeException error) {
                    // HTTP exceptions may contain the webhook credential.
                    logger.warn("Discord webhook {} delivery failed ({})", route, error.getClass().getSimpleName());
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } finally {
            client.shutdownNow();
        }
    }

    private void send(HttpClient client, Post post) throws IOException, InterruptedException {
        var fields = new HashMap<String, Object>();
        fields.put("username", post.username());
        fields.put("content", post.content());
        fields.put("allowed_mentions", Map.of("parse", post.mentions()));
        fields.put("flags", 4);
        if (post.avatar() != null) {
            fields.put("avatar_url", post.avatar());
        }
        byte[] payload = JSON.writeValueAsBytes(fields);
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build();
        for (int attempt = 0; attempt < 3 && !closed; attempt++) {
            var response = client.send(request, HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            if (status / 100 == 2) {
                return;
            }
            if (status != 429) {
                logger.warn("Discord webhook {} rejected a message (HTTP {})", route, status);
                if (status == 401 || status == 403 || status == 404) {
                    closed = true;
                }
                return;
            }
            double seconds = Double.parseDouble(response.headers().firstValue("Retry-After").orElse("2"));
            Thread.sleep(Math.max(250, (long) Math.ceil(seconds * 1000)));
        }
        if (!closed) {
            logger.warn("Discord webhook {} still rate limited, dropping a chat message", route);
        }
    }

    @Override
    public void close() {
        closed = true;
        worker.interrupt();
        queue.clear();
    }
}
