package dev.tkkr.moonbase.minecraft.mixin;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.RootCommandNode;
import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Records the complete command tree for {@code command-restrictions} and leaves disabled and hidden commands out of
 * the command list a player receives.
 */
@Mixin(Commands.class)
abstract class CommandTreeMixin {
    @Shadow @Final private CommandDispatcher<CommandSourceStack> dispatcher;

    @Inject(method = "<init>*", at = @At("RETURN"))
    private void moonbase$tree(CallbackInfo callback) {
        MinecraftUtilities.commandTree(dispatcher);
    }

    @Redirect(method = "sendCommands", at = @At(value = "NEW", target = "(Lcom/mojang/brigadier/tree/RootCommandNode;"
            + "Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket$NodeInspector;)"
            + "Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket;"))
    @SuppressWarnings({"rawtypes", "unchecked"})
    private ClientboundCommandsPacket moonbase$hide(RootCommandNode root, ClientboundCommandsPacket.NodeInspector inspector,
                                                    ServerPlayer player) {
        MinecraftUtilities.hideCommands(player, root);
        return new ClientboundCommandsPacket(root, inspector);
    }
}
