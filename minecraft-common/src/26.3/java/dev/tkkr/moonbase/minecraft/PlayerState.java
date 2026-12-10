package dev.tkkr.moonbase.minecraft;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.item.ItemStack;

/**
 * Player operations whose vanilla signatures changed in 26.3. Drops take a {@link Prediction}, and permanent
 * invulnerability is separate from the temporary invulnerability after damage.
 */
final class PlayerState {
    private PlayerState() {
    }

    /** Drops an item at the player's feet as a server-initiated drop that the player owns. */
    static void drop(ServerPlayer player, ItemStack stack) {
        player.drop(stack, false, Prediction.SERVER_ONLY);
    }

    static boolean invulnerable(ServerPlayer player) {
        return player.isPermanentlyInvulnerable();
    }

    static void setInvulnerable(ServerPlayer player, boolean invulnerable) {
        player.setPermanentlyInvulnerable(invulnerable);
    }
}
