package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.CombatTracker;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ServerPlayer.class)
abstract class VanishDeathMixin {
    // Use vanilla's disabled-messages branch for hidden victims, including the blank combat kill packet.
    @Redirect(method = "die", at = @At(value = "INVOKE", ordinal = 0, target =
            "Lnet/minecraft/world/level/gamerules/GameRules;get(Lnet/minecraft/world/level/gamerules/GameRule;)Ljava/lang/Object;"))
    private Object moonbase$showDeath(GameRules rules, GameRule<?> rule) {
        if (rule == GameRules.SHOW_DEATH_MESSAGES && MinecraftVanish.concealed(((ServerPlayer) (Object) this).getUUID())) {
            return false;
        }
        return rules.get(rule);
    }

    @Redirect(method = "die", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/world/damagesource/CombatTracker;getDeathMessage()Lnet/minecraft/network/chat/Component;"))
    private Component moonbase$reason(CombatTracker tracker) {
        return MinecraftVanish.deathMessage((ServerPlayer) (Object) this, tracker.getDeathMessage());
    }

    // Only the public branch reaches this call. Team-only and disabled announcements never do.
    @ModifyArg(method = "die", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"), index = 0)
    private Component moonbase$publicDeath(Component message) {
        MinecraftUtilities.publicDeath((ServerPlayer) (Object) this, message);
        return message;
    }
}
