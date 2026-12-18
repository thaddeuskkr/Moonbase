package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.CombatTracker;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CombatTracker.class)
abstract class CombatDamageMixin {
    @Shadow @Final private LivingEntity mob;

    // Vanilla records damage after mitigation and absorption, but before a lethal hit calls die.
    @Inject(method = "recordDamage", at = @At("HEAD"))
    private void moonbase$combat(DamageSource source, float damage, CallbackInfo callback) {
        if (damage > 0 && mob instanceof ServerPlayer victim && source.getEntity() instanceof ServerPlayer attacker) {
            MinecraftUtilities.combatHit(attacker, victim);
        }
    }
}
