package dev.tkkr.apolune.fabric;

import com.mojang.brigadier.tree.CommandNode;
import dev.tkkr.apolune.fabric.mixin.VanillaCommandRequirement;
import dev.tkkr.apolune.minecraft.MinecraftUtilities;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.util.Set;

/** Vanilla command predicates adapted from DrexHD/VanillaPermissions (MIT). */
final class VanillaPermissions {
    private static final Set<String> EXTERNAL_MODERATION = Set.of(
            "ban", "ban-ip", "banlist", "kick", "pardon", "pardon-ip", "whitelist");

    private VanillaPermissions() {
    }

    static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> {
            for (CommandNode<CommandSourceStack> node : dispatcher.getRoot().getChildren()) {
                if (!EXTERNAL_MODERATION.contains(node.getName()) && node.getRedirect() == null) {
                    apply(node, "minecraft.command." + node.getName());
                }
            }
        });
    }

    private static void apply(CommandNode<CommandSourceStack> node, String permission) {
        var nativeRequirement = node.getRequirement();
        ((VanillaCommandRequirement) node).apolune$requirement(FabricCommandChecks.wrap(source -> {
            boolean fallback = nativeRequirement.test(source);
            return !(source.getEntity() instanceof ServerPlayer player)
                    ? fallback : MinecraftUtilities.checkPermission(player, permission, fallback);
        }));
        for (var child : node.getChildren()) {
            if (child.getRedirect() == null) {
                apply(child, permission + "." + child.getName());
            }
        }
    }
}
