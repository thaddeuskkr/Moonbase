package me.drex.vanillapermissions.mixin.selector;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import me.drex.vanillapermissions.util.Permission;
import me.lucko.fabric.api.permissions.v0.Permissions;
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionContextOwner;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ParseContext;
import net.minecraft.world.entity.Entity;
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
        // Fabric can return the player's parse context here, despite the key's generic type.
        Object candidate = context.get(PermissionContext.COMMAND_SOURCE_STACK);
        if (candidate instanceof CommandSourceStack source) {
            return Permissions.check(source, Permission.SELECTOR, original);
        }
        Object target = context.get(PermissionContext.ENTITY);
        return target instanceof Entity entity ? Permissions.check(entity, Permission.SELECTOR, original) : original;
    }
}
