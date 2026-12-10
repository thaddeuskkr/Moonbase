package me.drex.vanillapermissions.mixin.selector;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import me.drex.vanillapermissions.util.Permission;
import me.lucko.fabric.api.permissions.v0.Permissions;
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionContextOwner;
import net.minecraft.commands.ParseContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ParseContext.class)
public interface EntitySelectorParserMixin {
    @ModifyReturnValue(method = "allowsSelectors", at = @At("RETURN"))
    private boolean addSelectorPermission(boolean original) {
        if (!(this instanceof PermissionContextOwner owner)) {
            return original;
        }
        PermissionContext context = owner.getPermissionContext();
        var source = context.get(PermissionContext.COMMAND_SOURCE_STACK);
        if (source != null) {
            return Permissions.check(source, Permission.SELECTOR, original);
        }
        var entity = context.get(PermissionContext.ENTITY);
        return entity == null ? original : Permissions.check(entity, Permission.SELECTOR, original);
    }
}
