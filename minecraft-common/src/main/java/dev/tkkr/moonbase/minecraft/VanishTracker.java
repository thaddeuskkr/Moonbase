package dev.tkkr.moonbase.minecraft;

import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/** Implemented on vanilla's per-entity tracker, to recheck which players see an entity. */
public interface VanishTracker {
    void moonbase$updatePlayers(List<ServerPlayer> players);
}
