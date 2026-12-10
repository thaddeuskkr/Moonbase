package me.drex.vanillapermissions.mixin.debugchart;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import me.drex.vanillapermissions.util.Permission;
import me.lucko.fabric.api.permissions.v0.Permissions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.debug.ServerDebugSubscribers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerDebugSubscribers.class)
public class DebugSampleSubscriptionTrackerMixin {
    @ModifyExpressionValue(
        method = "hasRequiredPermissions",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;isOp(Lnet/minecraft/server/players/NameAndId;)Z"
        )
    )
    public boolean addDebugChartPermission2(boolean original, @Local(argsOnly = true) ServerPlayer serverPlayer) {
        return Permissions.check(serverPlayer, Permission.DEBUG_CHART, original);
    }
}
