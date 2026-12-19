package dev.tkkr.moonbase.fabric.forwarding;

import com.mojang.authlib.GameProfile;

import java.util.concurrent.CompletableFuture;

/** One request per login, shared by the network thread and Fabric's login tick. */
public final class ForwardingQuery {
    enum Phase { HELLO, QUERY_START }

    private volatile Phase phase;
    final CompletableFuture<GameProfile> verified = new CompletableFuture<>();

    synchronized boolean begin(Phase phase) {
        if (this.phase != null) {
            return false;
        }
        this.phase = phase;
        return true;
    }

    boolean resumeHello() {
        return phase == Phase.HELLO;
    }

    boolean startedAtQueryStart() {
        return phase == Phase.QUERY_START;
    }
}
