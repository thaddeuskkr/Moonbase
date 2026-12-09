package dev.tkkr.apolune.minecraft.mixin;

import dev.tkkr.apolune.minecraft.MinecraftUtilities;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ServerPlayerGameMode.class)
abstract class UnlimitedBlocksMixin {
    @Redirect(method = "useItemOn", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/item/ItemStack;useOn(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult apolune$refill(ItemStack stack, UseOnContext context) {
        boolean refill = context.getPlayer() instanceof ServerPlayer player
                && !player.getAbilities().instabuild && MinecraftUtilities.isUnlimited(player, stack);
        int amount = stack.getCount();
        InteractionResult result = stack.useOn(context);
        if (refill && result.consumesAction() && stack.getCount() == amount - 1) {
            stack.setCount(amount);
        }
        return result;
    }
}
