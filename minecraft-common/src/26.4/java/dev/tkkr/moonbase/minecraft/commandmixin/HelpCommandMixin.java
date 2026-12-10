package dev.tkkr.moonbase.minecraft.commandmixin;

import dev.tkkr.moonbase.minecraft.SourceParseContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ParseContext;
import net.minecraft.server.commands.HelpCommand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Attaches the command source to the parse context that {@code /help} lists commands with. */
@Mixin(HelpCommand.class)
abstract class HelpCommandMixin {
    @Redirect(method = "*", require = 0, at = @At(value = "INVOKE", target =
            "Lnet/minecraft/commands/ParseContext;of(Lnet/minecraft/commands/CommandSourceStack;)Lnet/minecraft/commands/ParseContext;"))
    private static ParseContext moonbase$source(CommandSourceStack source) {
        return new SourceParseContext(ParseContext.of(source), source);
    }
}
