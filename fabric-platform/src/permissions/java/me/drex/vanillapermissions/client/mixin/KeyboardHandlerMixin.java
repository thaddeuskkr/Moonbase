package me.drex.vanillapermissions.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {

    @ModifyExpressionValue(
        method = "handleDebugKeys",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/permissions/PermissionCheck;check(Lnet/minecraft/server/permissions/PermissionSet;)Z"
        )
    )
    public boolean allowDebugKeys(boolean original) {
        return true;
    }


}
