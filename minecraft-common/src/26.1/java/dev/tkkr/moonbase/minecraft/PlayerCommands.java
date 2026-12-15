package dev.tkkr.moonbase.minecraft;

import net.minecraft.server.level.ServerPlayer;

/** Runs a command as a player the way the server runs one the player typed. */
final class PlayerCommands {
    private PlayerCommands() {
    }

    /** Runs {@code command}, with or without its slash. {@code sourceContexts} only matters since 26.4. */
    static void run(ServerPlayer player, String command, boolean sourceContexts) {
        player.level().getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack(), command);
    }
}
