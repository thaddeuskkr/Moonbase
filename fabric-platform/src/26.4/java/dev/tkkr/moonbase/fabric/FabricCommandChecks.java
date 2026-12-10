package dev.tkkr.moonbase.fabric;

import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionContextOwner;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;
import net.minecraft.commands.CommandSourceStack;
import dev.tkkr.moonbase.minecraft.SourcelessRequirement;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.permissions.PermissionSetSupplier;

import java.util.function.Predicate;

public final class FabricCommandChecks {
    static com.mojang.brigadier.arguments.ArgumentType<String> arguments() {
        return net.minecraft.commands.arguments.StringArgument.greedyString();
    }

    @SuppressWarnings("unchecked")
    public static Predicate<CommandSourceStack> wrap(Predicate<CommandSourceStack> predicate) {
        Predicate<?> supported = PermissionPredicates.custom(context -> {
            Object candidate = context.get(PermissionContext.COMMAND_SOURCE_STACK);
            if (candidate instanceof CommandSourceStack source) {
                return predicate.test(source);
            }
            if (context.get(PermissionContext.ENTITY) instanceof ServerPlayer player) {
                return predicate.test(player.createCommandSourceStack());
            }
            // A context without a source, such as a data-pack function being loaded, has only a permission level.
            return SourcelessRequirement.testWithoutSource(predicate, new SourcelessContext(context));
        }, false);
        return (Predicate<CommandSourceStack>) supported;
    }

    /** A permission context without a command source, passed on so wrapped vanilla checks still see it. */
    private record SourcelessContext(PermissionContext context) implements PermissionSetSupplier, PermissionContextOwner {
        @Override
        public PermissionSet permissions() {
            return LevelBasedPermissionSet.forLevel(context.permissionLevel());
        }

        @Override
        public PermissionContext getPermissionContext() {
            return context;
        }
    }

    public static com.mojang.brigadier.arguments.ArgumentType<String> word() {
        return net.minecraft.commands.arguments.StringArgument.word();
    }

    public static com.mojang.brigadier.arguments.ArgumentType<Integer> operatorLevel() {
        return net.minecraft.commands.arguments.IntegerArgument.integer(0, 4);
    }

    public static boolean canParse(CommandSourceStack source, String input) {
        try {
            source.getServer().getCommands().parseBox()
                    .parse(input, net.minecraft.commands.ParseContext.of(source)).unpack();
            return true;
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException denied) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    public static java.util.Collection<String> path(
            CommandSourceStack source, com.mojang.brigadier.tree.CommandNode<CommandSourceStack> node) {
        var dispatcher = source.getServer().getCommands().parseBox().dispatcher;
        var nativeNode = (com.mojang.brigadier.tree.CommandNode<net.minecraft.commands.ParseContext>) (Object) node;
        return dispatcher.getPath(nativeNode);
    }
}
