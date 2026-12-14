package dev.tkkr.moonbase.minecraft.mixin;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.RootCommandNode;
import dev.tkkr.moonbase.minecraft.MinecraftUtilities;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Records the complete command tree for {@code command-restrictions}, since 26.4 keeps only converted copies of it, and
 * leaves disabled and hidden commands out of the command list a player receives.
 */
@Mixin(SuggestionBox.class)
abstract class CommandTreeMixin {
    @Inject(method = "fromFullTree", at = @At("HEAD"))
    private static void moonbase$tree(CommandDispatcher<CommandSourceStack> dispatcher,
                                      CallbackInfoReturnable<SuggestionBox> callback) {
        MinecraftUtilities.commandTree(dispatcher);
    }

    @Redirect(method = "toPacket", at = @At(value = "NEW", target = "(Lcom/mojang/brigadier/tree/RootCommandNode;"
            + "Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket$NodeInspector;)"
            + "Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket;"))
    @SuppressWarnings({"rawtypes", "unchecked"})
    private ClientboundCommandsPacket moonbase$hide(RootCommandNode root, ClientboundCommandsPacket.NodeInspector inspector,
                                                    ServerPlayer player) {
        MinecraftUtilities.hideCommands(player, root);
        return new ClientboundCommandsPacket(root, inspector);
    }
}
