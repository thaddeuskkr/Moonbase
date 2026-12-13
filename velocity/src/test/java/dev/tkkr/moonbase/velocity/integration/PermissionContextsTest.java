package dev.tkkr.moonbase.velocity.integration;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PermissionContextsTest {
    @Test
    void keepsOtherPluginContextsAndReplacesTheProxyServerName() {
        var merged = PermissionContexts.merge(List.of(
                Map.entry("server", "proxy"),
                Map.entry("world", "survival"),
                Map.entry("crackauth:offline", "true")), "survival", Map.of());

        assertEquals(List.of(
                Map.entry("world", "survival"),
                Map.entry("crackauth:offline", "true"),
                Map.entry("server", "survival")), merged);
    }

    @Test
    void withoutCalculatedContextsMatchesTheOldContextSet() {
        assertEquals(List.of(Map.entry("server", "lobby")),
                PermissionContexts.merge(List.of(), "lobby", Map.of()));
    }

    @Test
    void backendContextsReplaceCalculatedValuesUnderTheSameKey() {
        var merged = PermissionContexts.merge(List.of(
                Map.entry("world", "survival"),
                Map.entry("gamemode", "creative")), "survival", Map.of("world", "world_nether"));

        assertEquals(List.of(
                Map.entry("gamemode", "creative"),
                Map.entry("server", "survival"),
                Map.entry("world", "world_nether")), merged);
    }

    @Test
    void keepsEveryValueOfARepeatedKey() {
        var merged = PermissionContexts.merge(List.of(
                Map.entry("region", "spawn"),
                Map.entry("region", "market")), "hub", Map.of());

        assertEquals(List.of(
                Map.entry("region", "spawn"),
                Map.entry("region", "market"),
                Map.entry("server", "hub")), merged);
    }
}
