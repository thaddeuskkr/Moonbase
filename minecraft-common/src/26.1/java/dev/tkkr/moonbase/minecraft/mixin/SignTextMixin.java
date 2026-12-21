package dev.tkkr.moonbase.minecraft.mixin;

import dev.tkkr.moonbase.minecraft.MinecraftSigns;
import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.function.UnaryOperator;

@Mixin(SignBlockEntity.class)
abstract class SignTextMixin {
    @Redirect(method = "updateSignText", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/entity/SignBlockEntity;updateText(Ljava/util/function/UnaryOperator;Z)Z"))
    private boolean moonbase$format(SignBlockEntity sign, UnaryOperator<SignText> update, boolean side,
                                    Player author, boolean editedSide, java.util.List<?> lines) {
        var editor = MinecraftUtilities.signs();
        if (editor == null || !(author instanceof ServerPlayer player)) return sign.updateText(update, side);
        var format = editor.formatting(player);
        return sign.updateText(before -> {
            var submitted = update.apply(before);
            var result = submitted;
            for (int i = 0; i < 4; i++) {
                result = result.setMessage(i,
                        MinecraftSigns.line(format, before.getMessage(i, false), submitted.getMessage(i, false)),
                        MinecraftSigns.line(format, before.getMessage(i, true), submitted.getMessage(i, true)));
            }
            return result;
        }, side);
    }
}
