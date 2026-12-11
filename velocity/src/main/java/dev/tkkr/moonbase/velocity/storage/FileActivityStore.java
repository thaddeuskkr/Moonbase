package dev.tkkr.moonbase.velocity.storage;

import dev.tkkr.moonbase.utility.PlayerActivity;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Activity for a single proxy, kept in {@code player-activity.properties}. */
public final class FileActivityStore implements ActivityStore {
    private final PlayerActivity activity;

    public FileActivityStore(PlayerActivity activity) {
        this.activity = activity;
    }

    @Override
    public void connect(UUID id, String name, String server, Object session) {
        activity.connect(id, name, server, session);
    }

    @Override
    public void disconnect(UUID id, Object session) {
        activity.disconnect(id, session);
    }

    @Override
    public void hidden(UUID id, boolean hidden) {
        // Every recorded session belongs to this proxy, which checks vanish itself.
    }

    @Override
    public CompletionStage<Lookup> find(String name) {
        return lookup(activity.find(name));
    }

    @Override
    public CompletionStage<Lookup> find(UUID id) {
        return lookup(activity.find(id));
    }

    private static CompletionStage<Lookup> lookup(PlayerActivity.View view) {
        return CompletableFuture.completedFuture(view == null ? null : new Lookup(view, false));
    }

    @Override
    public CompletionStage<PlayerActivity.Ranking> ranking(String server, int offset, int limit, UUID self) {
        return CompletableFuture.completedFuture(activity.ranking(server, offset, limit, self));
    }

    @Override
    public void checkpoint() throws IOException {
        activity.flush();
    }

    @Override
    public void close() throws IOException {
        activity.close();
    }
}
