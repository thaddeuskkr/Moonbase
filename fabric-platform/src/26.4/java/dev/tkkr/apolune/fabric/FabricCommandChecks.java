package dev.tkkr.apolune.fabric;

import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.Predicate;

final class FabricCommandChecks {
    static com.mojang.brigadier.arguments.ArgumentType<String> arguments() {
        return net.minecraft.commands.arguments.StringArgument.greedyString();
    }

    @SuppressWarnings("unchecked")
    static Predicate<CommandSourceStack> wrap(Predicate<CommandSourceStack> predicate) {
        Predicate<?> supported = PermissionPredicates.custom(context -> {
            Object candidate = context.get(PermissionContext.COMMAND_SOURCE_STACK);
            if (candidate instanceof CommandSourceStack source) {
                return predicate.test(source);
            }
            return context.get(PermissionContext.ENTITY) instanceof ServerPlayer player
                    && predicate.test(player.createCommandSourceStack());
        }, false);
        return (Predicate<CommandSourceStack>) supported;
    }
}
