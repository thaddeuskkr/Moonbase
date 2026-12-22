package dev.tkkr.moonbase.minecraft;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

/** Player operations whose vanilla signatures changed in 26.3. */
final class PlayerState {
    private PlayerState() {
    }

    /** Drops an item at the player's feet as a server-initiated drop that the player owns. */
    static void drop(ServerPlayer player, ItemStack stack) {
        player.drop(stack, false, true);
    }

    static boolean offhandUseOn(ServerboundUseItemOnPacket packet, BlockPos block) {
        return packet.getHand() == InteractionHand.OFF_HAND && packet.getHitResult().getBlockPos().equals(block);
    }

    static boolean invulnerable(ServerPlayer player) {
        return player.isInvulnerable();
    }

    static void setInvulnerable(ServerPlayer player, boolean invulnerable) {
        player.setInvulnerable(invulnerable);
    }
}
