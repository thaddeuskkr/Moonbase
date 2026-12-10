package me.drex.vanillapermissions.mixin.selector.argument;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.ScoreHolderArgument;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.scores.ScoreHolder;

import static me.drex.vanillapermissions.util.ArgumentPermission.validateLimit;

@Mixin(ScoreHolderArgument.class)
public abstract class ScoreHolderArgumentMixin {

    @Inject(
        method = "getNames(Lnet/minecraft/server/MinecraftServer;Lcom/mojang/brigadier/context/CommandContext;Ljava/lang/String;Lnet/minecraft/commands/arguments/ScoreHolderArgument$WildcardSupplier;)Ljava/util/Collection;",
        at = @At("RETURN")
    )
    private static void addScoreHoldersPermission(MinecraftServer server, CommandContext<CommandSourceStack> commandContext, String string, ScoreHolderArgument.WildcardSupplier supplier, CallbackInfoReturnable<Collection<? extends ScoreHolder>> cir) throws CommandSyntaxException {
        validateLimit(commandContext, string, cir.getReturnValue().size());
    }
}
