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
    public TeleportPreferences.Preference get(UUID player) {
        return preferences.get(player);
    }

    @Override
    public CompletionStage<Void> trust(UUID player, UUID target, boolean allow) {
        try {
            preferences.trust(player, target, allow);
            return CompletableFuture.completedFuture(null);
        } catch (IOException failure) {
            return CompletableFuture.failedFuture(failure);
        }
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
