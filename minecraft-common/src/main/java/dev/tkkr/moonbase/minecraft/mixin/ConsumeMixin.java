package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class ConsumeMixin {
    @Unique private ItemStack moonbase$consumed;

    @Inject(method = "completeUsingItem", at = @At("HEAD"))
    private void moonbase$beforeConsume(CallbackInfo callback) {
        if ((Object) this instanceof ServerPlayer player) {
            moonbase$consumed = MinecraftUtilities.refillCandidate(player, player.getUseItem());
        }
    }

    @Inject(method = "completeUsingItem", at = @At("RETURN"))
    private void moonbase$afterConsume(CallbackInfo callback) {
        if ((Object) this instanceof ServerPlayer player && moonbase$consumed != null) {
            MinecraftUtilities.refill(player, moonbase$consumed);
            moonbase$consumed = null;
        }
    }
}
