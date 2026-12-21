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
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ServerPlayerGameMode.class)
abstract class UnlimitedBlocksMixin {
    @Shadow @Final protected ServerPlayer player;
    @Unique private ItemStack moonbase$lastItem = ItemStack.EMPTY;

    @Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
    private void moonbase$onBlock(ServerPlayer player, Level level, ItemStack stack, InteractionHand hand,
                                  BlockHitResult hit, CallbackInfoReturnable<InteractionResult> callback) {
        if (hand == InteractionHand.MAIN_HAND && stack.isEmpty() && MinecraftUtilities.sit(player, hit.getBlockPos())) {
            callback.setReturnValue(InteractionResult.SUCCESS);
            return;
        }
        moonbase$lastItem = MinecraftUtilities.refillCandidate(player, stack);
    }

    @Inject(method = "useItem", at = @At("HEAD"))
    private void moonbase$beforeUse(ServerPlayer player, Level level, ItemStack stack, InteractionHand hand,
                                    CallbackInfoReturnable<InteractionResult> callback) {
        moonbase$lastItem = MinecraftUtilities.refillCandidate(player, stack);
    }

    @Inject(method = {"useItem", "useItemOn"}, at = @At("RETURN"))
    private void moonbase$afterUse(CallbackInfoReturnable<InteractionResult> callback) {
        var match = moonbase$lastItem;
        moonbase$lastItem = ItemStack.EMPTY;
        if (!match.isEmpty() && callback.getReturnValue().consumesAction()) {
            MinecraftUtilities.refill(player, match);
        }
    }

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
