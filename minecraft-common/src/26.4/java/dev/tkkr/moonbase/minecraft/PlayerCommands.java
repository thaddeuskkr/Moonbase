package dev.tkkr.moonbase.minecraft;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.ParseContext;
import net.minecraft.server.level.ServerPlayer;

/**
 * Runs a command as a player the way the server runs one the player typed. Since 26.4 the server parses a typed
 * command with {@code ParseContext.of(player)}, which loaders and mods extend separately from the
 * {@code ParseContext.of(source)} that {@code performPrefixedCommand} uses, so this parses with the player's context.
 */
final class PlayerCommands {
    private PlayerCommands() {
    }

    /**
     * Runs {@code command}, with or without its slash. With {@code sourceContexts}, the parse context carries the
     * command source as {@link SourceParseContext}, as Moonbase's {@code PlayerCommandMixin} does for typed commands on
     * Forge and NeoForge.
     */
    static void run(ServerPlayer player, String command, boolean sourceContexts) {
        String trimmed = Commands.trimOptionalPrefix(command);
        CommandSourceStack source = player.createCommandSourceStack();
        ParseContext context = ParseContext.of(player);
        if (sourceContexts) {
            context = new SourceParseContext(context, source);
        }
        Commands commands = player.level().getServer().getCommands();
        Commands.performCommand(source, commands.parseBox().parse(trimmed, context), trimmed);
    }
}
