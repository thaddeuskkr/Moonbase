package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.utility.TeleportPreferences;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Teleport preferences for a single proxy, kept in {@code teleport-preferences.properties}. */
public final class FileTeleportPreferenceStore implements TeleportPreferenceStore {
    private final TeleportPreferences preferences;

    public FileTeleportPreferenceStore(TeleportPreferences preferences) {
        this.preferences = preferences;
    }

    @Override
    public boolean autoAccept(UUID player) {
        return preferences.autoAccept(player);
    }

    @Override
    public boolean allowsTeleport(UUID player) {
        return preferences.allowsTeleport(player);
    }

    @Override
    public CompletionStage<Boolean> update(UUID player, boolean automatic, Boolean requested) {
        try {
            return CompletableFuture.completedFuture(preferences.update(player, automatic, requested));
        } catch (IOException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }
}
