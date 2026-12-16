package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftVanish;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.SleepStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.List;

@Mixin(SleepStatus.class)
abstract class VanishSleepMixin {
    /**
     * Counts only the players others can see, so the sleeping count shown to everyone leaves vanished players out,
     * unless nobody else is in the level.
     */
    @ModifyVariable(method = "update", at = @At("HEAD"), argsOnly = true)
    private List<ServerPlayer> moonbase$countVisible(List<ServerPlayer> players) {
        return MinecraftVanish.sleepers(players);
    }

    @ModifyVariable(method = "areEnoughDeepSleeping", at = @At("HEAD"), argsOnly = true)
    private List<ServerPlayer> moonbase$deepSleepersVisible(List<ServerPlayer> players) {
        return MinecraftVanish.sleepers(players);
    }
}
