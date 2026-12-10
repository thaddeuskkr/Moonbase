package dev.tkkr.moonbase.velocity.storage;

import java.util.UUID;
import java.util.concurrent.CompletionStage;

/** Teleport availability and auto-accept settings, read for players connected to this proxy. */
public interface TeleportPreferenceStore extends AutoCloseable {
    boolean autoAccept(UUID player);

    boolean allowsTeleport(UUID player);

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
