package dev.tkkr.moonbase.minecraft.commandmixin;

import dev.tkkr.moonbase.minecraft.SourceParseContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.ParseContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Attaches the command source to the parse context of commands that sources run. */
@Mixin(Commands.class)
abstract class CommandsMixin {
    @Redirect(method = "performPrefixedCommand", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/commands/ParseContext;of(Lnet/minecraft/commands/CommandSourceStack;)Lnet/minecraft/commands/ParseContext;"))
    private ParseContext moonbase$source(CommandSourceStack source) {
        return new SourceParseContext(ParseContext.of(source), source);
    }
}
