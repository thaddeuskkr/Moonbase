package dev.tkkr.moonbase.velocity.storage;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Teleport availability and auto-accept settings, read for players connected to this proxy. */
public interface TeleportPreferenceStore extends AutoCloseable {
    dev.tkkr.moonbase.utility.TeleportPreferences.Preference get(UUID player);

    CompletionStage<Void> trust(UUID player, UUID target, boolean allow);

    /** Check consent just before creating the request. Shared stores can refresh individual grants here. */
    default CompletionStage<Boolean> accepts(UUID player, UUID requester, boolean here) {
        return CompletableFuture.completedFuture(get(player).accepts(requester, here));
    }

    default boolean autoAccept(UUID player) {
        return get(player).autoAccept();
    }

    default boolean allowsTeleport(UUID player) {
        return get(player).enabled();
    }

    /**
     * Toggles auto-accept when {@code automatic} is true and teleport availability otherwise. A null
     * {@code requested} flips the current value. Completes with the new value once it is saved.
     */
    CompletionStage<Boolean> update(UUID player, boolean automatic, Boolean requested);

    /** Reads the player's settings when they join this proxy. */
    default void load(UUID player) {
    }

    /** Drops the player's cached settings when they leave this proxy. */
    default void forget(UUID player) {
    }

    @Override
    default void close() {
    }
}
