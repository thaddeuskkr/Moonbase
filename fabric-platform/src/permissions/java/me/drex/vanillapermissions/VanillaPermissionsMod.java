package me.drex.vanillapermissions;

import com.mojang.brigadier.tree.CommandNode;
import dev.tkkr.moonbase.fabric.FabricCommandChecks;
import dev.tkkr.moonbase.minecraft.SourcelessRequirement;
import me.drex.vanillapermissions.mixin.CommandNodeAccessor;
import me.drex.vanillapermissions.util.JoinCache;
import me.drex.vanillapermissions.util.Permission;
import me.lucko.fabric.api.permissions.v0.Permissions;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.Identifier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.function.Predicate;

import static me.drex.vanillapermissions.util.Permission.build;

public class VanillaPermissionsMod implements ModInitializer {

    public static final String MOD_ID = "vanilla-permissions";
    public static final Identifier MODIFY_VANILLA_PERMISSIONS_PHASE = id("modify_vanilla_permissions");
    public static final Logger LOGGER = LogManager.getLogger();

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.addPhaseOrdering(VanillaPermissionsMod.MODIFY_VANILLA_PERMISSIONS_PHASE, Event.DEFAULT_PHASE);
        CommandRegistrationCallback.EVENT.register(VanillaPermissionsMod.MODIFY_VANILLA_PERMISSIONS_PHASE, (dispatcher, registryAccess, environment) -> {
            for (CommandNode<CommandSourceStack> node : dispatcher.getRoot().getChildren()) {
                alterCommandChildNode(node.getName(), node);
            }
            LOGGER.info("Loaded Fabric Permissions");
        });
        JoinCache.initialize();
    }

    @SuppressWarnings("unchecked")
    private void alterCommandChildNode(String name, CommandNode<CommandSourceStack> commandNode) {
        LOGGER.debug("Alter command node {}", name);
        for (CommandNode<CommandSourceStack> child : commandNode.getChildren()) {
            alterCommandChildNode(build(name, child.getName()), child);
        }
        ((CommandNodeAccessor<CommandSourceStack>) commandNode).setRequirement(createPredicate(name, commandNode.getRequirement()));
    }

    private Predicate<CommandSourceStack> createPredicate(String name, Predicate<CommandSourceStack> fallback) {
        String permission = Permission.COMMAND.formatted(name);
        // A context without a source, such as a data-pack function being loaded, keeps the vanilla answer.
        return FabricCommandChecks.wrap(new SourcelessRequirement(source -> {
            TriState decision;
            try {
                decision = Permissions.getPermissionValue(source, permission);
            } catch (RuntimeException unavailable) {
                decision = TriState.DEFAULT;
            }
            return switch (decision) {
                case TRUE -> true;
                case FALSE -> false;
                case DEFAULT -> fallback.test(source);
            };
        }, context -> SourcelessRequirement.vanilla(fallback, context)));
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }
}
