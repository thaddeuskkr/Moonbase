package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.permission.Tristate;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ResolvedPlaceholder;
import dev.tkkr.moonbase.placeholder.MiniPlaceholderResolver;
import dev.tkkr.moonbase.placeholder.PlaceholderProtocol;
import dev.tkkr.moonbase.placeholder.PlaceholderToken;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

public final class ExternalPlaceholderService implements AutoCloseable {
    private final Function<ApprovedMessage, List<String>> templates;
    private final MiniPlaceholderResolver mini;
    private final Executor executor;
    private final Map<UUID, Request> pending = new ConcurrentHashMap<>();
    private volatile AppConfig.ExternalPlaceholders config;
    private volatile boolean closed;

    public ExternalPlaceholderService(AppConfig.ExternalPlaceholders config,
                                      Function<ApprovedMessage, List<String>> templates,
                                      MiniPlaceholderResolver mini, Executor executor) {
        this.config = config;
        this.templates = templates;
        this.mini = mini;
        this.executor = executor;
    }

    public void reconfigure(AppConfig.ExternalPlaceholders config) {
        this.config = config;
    }

    public CompletionStage<ApprovedMessage> enrich(CommandSource sender, ServerConnection origin,
                                                    ApprovedMessage message) {
        if (closed) {
            return CompletableFuture.failedFuture(shuttingDown());
        }
        AppConfig.ExternalPlaceholders current = config;
        if (!current.enabled) {
            return CompletableFuture.completedFuture(message);
        }
        Map<PlaceholderToken, Boolean> tokens = new LinkedHashMap<>();
        templates.apply(message).forEach(template -> collectTemplate(template, tokens));
        collectPlayerInput(sender, message.content(), tokens);
        if (tokens.isEmpty()) {
            return CompletableFuture.completedFuture(message);
        }

        if (sender instanceof Player player && player.getCurrentServer().orElse(null) != origin) {
            return CompletableFuture.completedFuture(message);
        }
        CompletionStage<Map<String, String>> backend = origin != null
                && origin.getServerInfo().getName().equals(message.senderServerId())
                ? request(origin, tokens, current.responseTimeoutMillis)
                : CompletableFuture.completedFuture(Map.of());
        CompletionStage<Map<String, String>> proxy = mini != null && tokens.keySet().stream()
                .anyMatch(token -> token.provider() == PlaceholderToken.Provider.MINI)
                ? CompletableFuture.supplyAsync(() -> proxyValues(sender, origin, tokens), executor)
                        .completeOnTimeout(Map.of(), current.responseTimeoutMillis, TimeUnit.MILLISECONDS)
                : CompletableFuture.completedFuture(Map.of());
        return backend.thenCombine(proxy, (backendValues, proxyValues) ->
                withValues(message, tokens, proxyValues, backendValues));
    }

    private Map<String, String> proxyValues(CommandSource sender, ServerConnection origin,
                                            Map<PlaceholderToken, Boolean> tokens) {
        if (sender instanceof Player player && player.getCurrentServer().orElse(null) != origin) {
            return Map.of();
        }
        Map<String, String> proxyValues = new LinkedHashMap<>();
        for (PlaceholderToken token : tokens.keySet()) {
            if (token.provider() == PlaceholderToken.Provider.MINI) {
                String value = mini.resolve(token, sender);
                if (value != null && value.length() <= PlaceholderProtocol.MAX_VALUE_LENGTH) {
                    proxyValues.put(token.text(), value);
                }
            }
        }
        return sender instanceof Player player && player.getCurrentServer().orElse(null) != origin
                ? Map.of() : proxyValues;
    }

    private CompletionStage<Map<String, String>> request(ServerConnection origin,
                                                        Map<PlaceholderToken, Boolean> tokens,
                                                        long timeoutMillis) {
        UUID id = UUID.randomUUID();
        Request request = new Request(origin, new CompletableFuture<>());
        pending.put(id, request);
        if (closed) {
            cancel(id, request);
            return request.result();
        }
        try {
            if (!origin.sendPluginMessage(CoordinateService.CHANNEL,
                    PlaceholderProtocol.request(id, tokens.keySet()))) {
                finish(id, request, Map.of());
                return request.result();
            }
        } catch (RuntimeException unavailable) {
            finish(id, request, Map.of());
            return request.result();
        }
        request.result().completeOnTimeout(Map.of(), timeoutMillis, TimeUnit.MILLISECONDS)
                .whenComplete((ignored, error) -> pending.remove(id, request));
        return request.result();
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(CoordinateService.CHANNEL)
                || !PlaceholderProtocol.matches(event.getData())) {
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection origin)) {
            return;
        }
        try {
            PlaceholderProtocol.Response response = PlaceholderProtocol.readResponse(event.getData());
            Request request = pending.get(response.requestId());
            if (request != null && request.origin() == origin) {
                finish(response.requestId(), request, response.values());
            }
        } catch (IOException malformedResponse) {
            // The request remains pending until its timeout.
        }
    }

    private void finish(UUID id, Request request, Map<String, String> result) {
        if (pending.remove(id, request)) {
            request.result().complete(result);
        }
    }

    @Override
    public void close() {
        closed = true;
        pending.forEach(this::cancel);
    }

    private void cancel(UUID id, Request request) {
        if (pending.remove(id, request)) {
            request.result().completeExceptionally(shuttingDown());
        }
    }

    private static IllegalStateException shuttingDown() {
        return new IllegalStateException("Moonbase is shutting down");
    }

    private static ApprovedMessage withValues(ApprovedMessage message,
                                              Map<PlaceholderToken, Boolean> tokens,
                                              Map<String, String> proxyValues,
                                              Map<String, String> backendValues) {
        List<ResolvedPlaceholder> resolved = new ArrayList<>();
        tokens.forEach((token, playerInput) -> {
            String value = backendValues.getOrDefault(token.text(), proxyValues.get(token.text()));
            if (value != null) {
                resolved.add(new ResolvedPlaceholder(token.text(), value, playerInput));
            }
        });
        return message.withResolvedPlaceholders(resolved);
    }

    static void collectTemplate(String template, Map<PlaceholderToken, Boolean> tokens) {
        if (template == null) {
            return;
        }
        var matcher = PlaceholderToken.pattern().matcher(template);
        while (tokens.size() < PlaceholderProtocol.MAX_TOKENS && matcher.find()) {
            PlaceholderToken token = PlaceholderToken.parse(matcher.group());
            if (token != null && !reserved(token)) {
                tokens.putIfAbsent(token, false);
            }
        }
    }

    static void collectPlayerInput(CommandSource sender, String content, Map<PlaceholderToken, Boolean> tokens) {
        var matcher = PlaceholderToken.pattern().matcher(content);
        while (matcher.find()) {
            PlaceholderToken token = PlaceholderToken.parse(matcher.group());
            if (token != null && !reserved(token)
                    && (tokens.containsKey(token) || tokens.size() < PlaceholderProtocol.MAX_TOKENS)
                    && allowed(sender, token)) {
                tokens.put(token, true);
            }
        }
    }

    private static boolean reserved(PlaceholderToken token) {
        if (token.provider() != PlaceholderToken.Provider.MINI) {
            return false;
        }
        String tag = token.name().toLowerCase(Locale.ROOT);
        return StandardTags.defaults().has(tag) || tag.equals("old_server") || tag.equals("new_server")
                || tag.equals("target_server");
    }

    private static boolean allowed(CommandSource sender, PlaceholderToken token) {
        String provider = token.provider().name().toLowerCase(Locale.ROOT);
        String node = Permissions.externalPlaceholder(provider, token.permissionName());
        Tristate value = sender.getPermissionValue(node);
        if (value == Tristate.UNDEFINED) {
            value = sender.getPermissionValue(Permissions.externalPlaceholder(provider, "*"));
        }
        if (value == Tristate.UNDEFINED) {
            value = sender.getPermissionValue(Permissions.ALL_EXTERNAL_PLACEHOLDERS);
        }
        return value == Tristate.TRUE;
    }

    private record Request(ServerConnection origin, CompletableFuture<Map<String, String>> result) {
    }
}
