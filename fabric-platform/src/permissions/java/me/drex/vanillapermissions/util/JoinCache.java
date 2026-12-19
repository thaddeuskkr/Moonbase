package me.drex.vanillapermissions.util;

import com.mojang.authlib.GameProfile;
import dev.tkkr.moonbase.fabric.forwarding.VelocityForwarding;
import me.drex.vanillapermissions.VanillaPermissionsMod;
import me.drex.vanillapermissions.mixin.cached_permission.ServerCommonPacketListenerImplAccessor;
import me.drex.vanillapermissions.mixin.cached_permission.ServerLoginPacketListenerImplAccessor;
import me.lucko.fabric.api.permissions.v0.Permissions;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.networking.v1.ServerLoginConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.network.Connection;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static me.drex.vanillapermissions.VanillaPermissionsMod.LOGGER;

public final class JoinCache {
    private static final String[] LOGIN_PERMISSIONS = {
            Permission.BYPASS_WHITELIST, Permission.BYPASS_PLAYER_LIMIT, Permission.BYPASS_FORCE_GAMEMODE
    };
    private record Login(Connection connection, Map<String, TriState> permissions) {
    }

    private static final Map<UUID, Login> CACHED_PERMISSIONS = new ConcurrentHashMap<>();

    private JoinCache() {
    }

    public static void initialize() {
        var phase = VanillaPermissionsMod.id("check_permissions");
        ServerLoginConnectionEvents.QUERY_START.addPhaseOrdering(Event.DEFAULT_PHASE, phase);
        ServerLoginConnectionEvents.QUERY_START.register(phase, (handler, server, sender, synchronizer) -> {
            if (!VelocityForwarding.waitsForForwardedProfile(handler)) {
                var login = (ServerLoginPacketListenerImplAccessor) handler;
                GameProfile profile = login.getAuthenticatedProfile();
                if (profile != null) {
                    synchronizer.waitFor(cache(profile, login.vanillaPermissions$getConnection()));
                }
            }
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> forget(
                handler.getPlayer().getUUID(), ((ServerCommonPacketListenerImplAccessor) handler).vanillaPermissions$getConnection()));
        ServerLoginConnectionEvents.DISCONNECT.register((handler, server) -> {
            var login = (ServerLoginPacketListenerImplAccessor) handler;
            GameProfile profile = login.getAuthenticatedProfile();
            if (profile != null) {
                forget(profile.id(), login.vanillaPermissions$getConnection());
            }
        });
    }

    public static CompletableFuture<Void> cache(GameProfile profile, Connection connection) {
        if (!connection.isConnected()) {
            return CompletableFuture.completedFuture(null);
        }
        Map<String, TriState> values = new ConcurrentHashMap<>();
        Login login = new Login(connection, values);
        CACHED_PERMISSIONS.compute(profile.id(), (ignored, current) ->
                connection.isConnected() ? login : current);
        if (!connection.isConnected()) {
            CACHED_PERMISSIONS.remove(profile.id(), login);
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<?>[] lookups = new CompletableFuture<?>[LOGIN_PERMISSIONS.length];
        for (int index = 0; index < LOGIN_PERMISSIONS.length; index++) {
            String permission = LOGIN_PERMISSIONS[index];
            lookups[index] = Permissions.getPermissionValue(profile.id(), permission)
                    .handle((result, failure) -> {
                        if (failure != null) {
                            LOGGER.warn("Failed to cache permission {} for {}", permission, profile.name(), failure);
                        } else {
                            values.put(permission, result);
                        }
                        return null;
                    });
        }
        return CompletableFuture.allOf(lookups);
    }

    public static TriState getCachedPermissions(UUID uuid, String permission) {
        Login login = CACHED_PERMISSIONS.get(uuid);
        return login == null ? TriState.DEFAULT : login.permissions().getOrDefault(permission, TriState.DEFAULT);
    }

    private static void forget(UUID uuid, Connection connection) {
        CACHED_PERMISSIONS.computeIfPresent(uuid,
                (ignored, login) -> login.connection() == connection ? null : login);
    }
}
