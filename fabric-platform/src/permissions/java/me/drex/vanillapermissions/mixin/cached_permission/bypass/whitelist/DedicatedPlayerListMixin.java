package me.drex.vanillapermissions.mixin.cached_permission.bypass.whitelist;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import me.drex.vanillapermissions.util.JoinCache;
import me.drex.vanillapermissions.util.Permission;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.players.NameAndId;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(DedicatedPlayerList.class)
public abstract class DedicatedPlayerListMixin {

    @ModifyReturnValue(
        method = "isWhiteListed",
        at = @At("RETURN")
    )
    public boolean addBypassWhitelistPermission(boolean original, NameAndId nameAndId) {
        if (original) {
            return true;
        }
        return JoinCache.getCachedPermissions(nameAndId.id(), Permission.BYPASS_WHITELIST).orElse(false);
    }

}
