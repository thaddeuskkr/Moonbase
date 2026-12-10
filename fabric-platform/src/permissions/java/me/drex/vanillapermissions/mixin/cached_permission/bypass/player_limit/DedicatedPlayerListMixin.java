package me.drex.vanillapermissions.mixin.cached_permission.bypass.player_limit;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.drex.vanillapermissions.util.JoinCache;
import me.drex.vanillapermissions.util.Permission;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.players.NameAndId;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(DedicatedPlayerList.class)
public abstract class DedicatedPlayerListMixin {

    @ModifyExpressionValue(
        method = "canBypassPlayerLimit",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/players/ServerOpList;canBypassPlayerLimit(Lnet/minecraft/server/players/NameAndId;)Z"

        )
    )
    public boolean addBypassPlayerLimitPermission(boolean original, NameAndId nameAndId) {
        return JoinCache.getCachedPermissions(nameAndId.id(), Permission.BYPASS_PLAYER_LIMIT).orElse(original);
    }

}
