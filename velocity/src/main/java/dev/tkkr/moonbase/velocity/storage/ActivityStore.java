package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.utility.PlayerStats;
import dev.tkkr.moonbase.utility.PlayerActivity;

import java.util.UUID;
import java.util.concurrent.CompletionStage;

/**
 * Playtime and last-seen records for the network. Sessions are reported by the proxy the player is connected to;
 * lookups may also return players connected to another proxy that shares the store.
 */
public interface ActivityStore extends AutoCloseable {
    record Lookup(PlayerActivity.View view) {
        public boolean hidden() {
            return view.hidden();
        }
    }

    default void connect(UUID id, String name, String server, Object session) {
        connect(id, name, server, session, false);
    }

    void connect(UUID id, String name, String server, Object session, boolean hidden);

    void disconnect(UUID id, Object session);

    /** Update only a current public session, using its backend's lifetime counters. */
    default void sample(UUID id, Object session, String server, PlayerStats stats) {}

    /** Records whether a player connected to this proxy is vanished. */
    void hidden(UUID id, boolean hidden);

    /** Completes with {@code null} when nothing is recorded for the player. */
    CompletionStage<Lookup> find(String name);

    /** Completes with {@code null} when nothing is recorded for the player. */
    CompletionStage<Lookup> find(UUID id);

    /**
     * Completes with a page of the playtime leaderboard for {@code server}, matched without regard to case, or for
     * total playtime when it is null, and the place of {@code self}.
     */
    CompletionStage<PlayerActivity.Ranking> ranking(String server, int offset, int limit, UUID self);

    /** Saves the time accumulated by connected players. */
    void checkpoint() throws Exception;

    /** Ends every session on this proxy and saves the result. */
    @Override
    void close() throws Exception;
}
