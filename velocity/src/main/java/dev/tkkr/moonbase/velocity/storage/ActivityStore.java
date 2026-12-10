package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.utility.PlayerActivity;

import java.util.UUID;
import java.util.concurrent.CompletionStage;

/**
 * Playtime and last-seen records for the network. Sessions are reported by the proxy the player is connected to;
 * lookups may also return players connected to another proxy that shares the store.
 */
public interface ActivityStore extends AutoCloseable {
    /**
     * A stored record. {@code hidden} reports that the player was vanished on another proxy, whose visibility rules
     * this proxy cannot check.
     */
    record Lookup(PlayerActivity.View view, boolean hidden) {
    }

    void connect(UUID id, String name, String server, Object session);

    void disconnect(UUID id, Object session);

    /** Records whether a player connected to this proxy is vanished. */
    void hidden(UUID id, boolean hidden);

    /** Completes with {@code null} when nothing is recorded for the player. */
    CompletionStage<Lookup> find(String name);

    /** Completes with {@code null} when nothing is recorded for the player. */
    CompletionStage<Lookup> find(UUID id);

    /** Saves the time accumulated by connected players. */
    void checkpoint() throws Exception;

    /** Ends every session on this proxy and saves the result. */
    @Override
    void close() throws Exception;
}
