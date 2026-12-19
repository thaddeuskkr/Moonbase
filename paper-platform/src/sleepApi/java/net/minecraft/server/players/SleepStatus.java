package net.minecraft.server.players;

import net.minecraft.server.level.ServerPlayer;
import java.util.List;

/** Compile-only signatures supplied at runtime by Paper. */
public class SleepStatus {
    public boolean update(List<ServerPlayer> players) { throw new UnsupportedOperationException(); }
    public boolean areEnoughDeepSleeping(int percentage, List<ServerPlayer> players) { throw new UnsupportedOperationException(); }
}
