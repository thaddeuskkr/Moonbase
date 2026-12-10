package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.permission.Tristate;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.ServerInfo;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.ResolvedPlaceholder;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.placeholder.PlaceholderProtocol;
import dev.tkkr.moonbase.placeholder.PlaceholderToken;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExternalPlaceholderServiceTest {
    @Test
    void wildcardAndPerPlaceholderPermissionsHonorMoreSpecificDenials() {
        Map<PlaceholderToken, Boolean> tokens = new LinkedHashMap<>();
        var permissions = Map.of(
                "moonbase.placeholder.*", Tristate.TRUE,
                "moonbase.placeholder.papi.server_secret", Tristate.FALSE);
        Player player = player(null, permissions);
        ExternalPlaceholderService.collectTemplate("<dark_gray>%server_secret%</dark_gray>", tokens);
        ExternalPlaceholderService.collectPlayerInput(player,
                "%server_secret% %player_name% %player:displayname% <example_name> <dark_gray>", tokens);

        assertEquals(Map.of("%server_secret%", false, "%player_name%", true,
                "%player:displayname%", true, "<example_name>", true), tokens.entrySet().stream()
                .collect(Collectors.toMap(entry -> entry.getKey().text(), Map.Entry::getValue)));

        tokens.clear();
        var granular = player(null, Map.of("moonbase.placeholder.fabric.player.displayname", Tristate.TRUE));
        ExternalPlaceholderService.collectPlayerInput(granular,
                "%player:displayname% %player:world% %player_name%", tokens);
        assertEquals(Set.of(PlaceholderToken.parse("%player:displayname%")), tokens.keySet());

        tokens.clear();
        var provider = player(null, Map.of("moonbase.placeholder.mini.*", Tristate.TRUE));
        ExternalPlaceholderService.collectPlayerInput(provider, "<example_name> %player_name%", tokens);
        assertEquals(Set.of(PlaceholderToken.parse("<example_name>")), tokens.keySet());
    }

    @Test
    void acceptsOnlyTheExactOriginConnectionAndCarriesTheApprovedSnapshot() throws Exception {
        AtomicReference<byte[]> packet = new AtomicReference<>();
        ServerConnection origin = backend("origin", packet);
        ServerConnection replacement = backend("origin", new AtomicReference<>());
        Player sender = player(origin, Map.of("moonbase.placeholder.papi.player_name", Tristate.TRUE));
        ApprovedMessage message = message("%player_name% %player_world%");
        try (var service = new ExternalPlaceholderService(new AppConfig.ExternalPlaceholders(),
                ignored -> List.of("%server_name% <message>"), null, Runnable::run)) {
            var waiting = service.enrich(sender, origin, message).toCompletableFuture();
            byte[] reply = PlaceholderProtocol.resolve(packet.get(), token -> switch (token.text()) {
                case "%player_name%" -> "Alice";
                case "%server_name%" -> "Origin Server";
                default -> throw new AssertionError("Unauthorized token sent to origin");
            });

            service.onPluginMessage(new PluginMessageEvent(sender, origin, CoordinateService.CHANNEL, reply));
            assertFalse(waiting.isDone());
            service.onPluginMessage(new PluginMessageEvent(replacement, sender, CoordinateService.CHANNEL, reply));
            assertFalse(waiting.isDone());
            service.onPluginMessage(new PluginMessageEvent(origin, sender, CoordinateService.CHANNEL, reply));
            assertEquals(Set.of(new ResolvedPlaceholder("%player_name%", "Alice", true),
                    new ResolvedPlaceholder("%server_name%", "Origin Server", false)),
                    Set.copyOf(waiting.join().resolvedPlaceholders()));
            assertEquals(message.content(), waiting.join().content());
        }
    }

    @Test
    void switchedSendersAndDisabledIntegrationPublishWithoutARequest() {
        AtomicReference<byte[]> packet = new AtomicReference<>();
        ServerConnection origin = backend("origin", packet);
        ServerConnection other = backend("other", packet);
        ApprovedMessage message = message("%player_name%");
        var config = new AppConfig.ExternalPlaceholders();
        try (var service = new ExternalPlaceholderService(config, ignored -> List.of("%server_name%"),
                null, Runnable::run)) {
            assertSame(message, service.enrich(player(other, Map.of()), origin, message).toCompletableFuture().join());
            config.enabled = false;
            assertSame(message, service.enrich(player(origin, Map.of()), origin, message).toCompletableFuture().join());
            assertNull(packet.get());
        }
    }

    @Test
    void timedOutBackendLeavesOriginalTokensVisible() {
        AtomicReference<byte[]> packet = new AtomicReference<>();
        ServerConnection origin = backend("origin", packet);
        ApprovedMessage message = message("Hello");
        var config = new AppConfig.ExternalPlaceholders();
        config.responseTimeoutMillis = 100;
        try (var service = new ExternalPlaceholderService(config, ignored -> List.of("%server_name%"),
                null, Runnable::run)) {
            assertSame(message, service.enrich(player(origin, Map.of()), origin, message).toCompletableFuture().join());
            assertTrue(PlaceholderProtocol.matches(packet.get()));
        }
    }

    private static ApprovedMessage message(String content) {
        return new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "global", "Global", "global", ChannelScope.GLOBAL, UUID.randomUUID(),
                "Alice", "origin", "", "", content, Set.of(), null, Set.of());
    }

    private static Player player(ServerConnection origin, Map<String, Tristate> permissions) {
        return proxy(Player.class, (proxy, method, arguments) -> switch (method.getName()) {
            case "getCurrentServer" -> Optional.ofNullable(origin);
            case "getPermissionValue" -> permissions.getOrDefault(arguments[0], Tristate.UNDEFINED);
            default -> throw new AssertionError(method.getName());
        });
    }

    private static ServerConnection backend(String name, AtomicReference<byte[]> packet) {
        return proxy(ServerConnection.class, (proxy, method, arguments) -> switch (method.getName()) {
            case "getServerInfo" -> new ServerInfo(name, new InetSocketAddress("localhost", 25565));
            case "sendPluginMessage" -> {
                assertSame(CoordinateService.CHANNEL, arguments[0]);
                packet.set((byte[]) arguments[1]);
                yield true;
            }
            default -> throw new AssertionError(method.getName());
        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
