package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ServerPlayerGameMode.class)
abstract class UnlimitedBlocksMixin {
    @Redirect(method = "useItemOn", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/item/ItemStack;useOn(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult moonbase$refill(ItemStack stack, UseOnContext context) {
        ServerPlayer player = context.getPlayer() instanceof ServerPlayer serverPlayer ? serverPlayer : null;
        boolean refill = player != null && !player.getAbilities().instabuild && MinecraftUtilities.isUnlimited(player, stack);
        int slot = !refill ? -1 : context.getHand() == InteractionHand.OFF_HAND
                ? Inventory.SLOT_OFFHAND : player.getInventory().getSelectedSlot();
        int amount = stack.getCount();
        InteractionResult result = stack.useOn(context);
        if (refill && result.consumesAction() && stack.getCount() == amount - 1
                && player.getInventory().getItem(slot) == stack) {
            stack.setCount(amount);
            // The server count did not change, so the normal slot diff cannot undo client prediction.
            player.connection.send(new ClientboundSetPlayerInventoryPacket(slot, stack.copy()));
        }
        return result;
    }
}
