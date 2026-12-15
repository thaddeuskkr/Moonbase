package dev.tkkr.moonbase.velocity.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.utility.ClickArguments;
import dev.tkkr.moonbase.utility.CommandAliases;
import dev.tkkr.moonbase.utility.CommandTree;
import dev.tkkr.moonbase.velocity.service.ResponseService;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Registers {@code command-aliases} as Velocity commands. Running one runs its expanded command as if the player typed
 * it: Moonbase's command listeners decide it first, so {@code command-restrictions} and the vanilla forwarding of
 * {@code tp} and {@code list} still apply. Velocity runs it when it has the command, and otherwise the player's
 * current server receives it as an unsigned command.
 */
final class AliasCommands {
    private AliasCommands() {
    }

    /** The alias under {@code label}, its own name or its {@code moonbase:} name. */
    static BrigadierCommand brigadier(String label, CommandAliases.Alias alias, ProxyServer proxy,
                                      ResponseService responses) {
        Command<CommandSource> executor = context -> {
            run(context, alias, proxy, responses);
            return Command.SINGLE_SUCCESS;
        };
        LiteralArgumentBuilder<CommandSource> literal = BrigadierCommand.literalArgumentBuilder(label)
                .requires(source -> alias.permission() == null || source.hasPermission(alias.permission()))
                .executes(executor);
        CommandAliases.attach(literal, alias, StringArgumentType.word(), StringArgumentType.greedyString(),
                executor);
        return new BrigadierCommand(literal);
    }

    static List<String> labels(CommandAliases.Alias alias) {
        return List.of(alias.name(), "moonbase:" + alias.name());
    }

    private static void run(CommandContext<CommandSource> context, CommandAliases.Alias alias, ProxyServer proxy,
                            ResponseService responses) {
        CommandSource source = context.getSource();
        String command = alias.expand(CommandTree.rest(context)).orElse(null);
        if (command == null) {
            String usage = alias.usage();
            source.sendMessage(responses.backend(CommandAliases.USAGE_KEY, CommandAliases.USAGE_FALLBACK,
                    ResponseService.text("usage", usage),
                    ResponseService.text("suggestion", ClickArguments.suggestion(usage))));
            return;
        }
        if (!(source instanceof Player player)) {
            proxy.getCommandManager().executeAsync(source, command);
            return;
        }
        if (command.length() > CommandAliases.MAX_COMMAND_LENGTH) {
            player.sendMessage(responses.backend(CommandAliases.TOO_LONG_KEY, CommandAliases.TOO_LONG_FALLBACK));
            return;
        }
        dispatch(proxy, player, command);
    }

    /**
     * Runs {@code command} as Velocity runs one a player typed: the command listeners may deny, rewrite, or forward
     * it, then Velocity runs it, or the backend does when Velocity has no such command for this player.
     */
    static CompletableFuture<Void> dispatch(ProxyServer proxy, Player player, String command) {
        return proxy.getEventManager().fire(new CommandExecuteEvent(player, command)).thenCompose(event -> {
            CommandExecuteEvent.CommandResult result = event.getResult();
            String effective = result.getCommand().orElse(command);
            if (result.isForwardToServer()) {
                forward(player, effective);
                return CompletableFuture.completedFuture(null);
            }
            if (!result.isAllowed()) {
                return CompletableFuture.completedFuture(null);
            }
            return proxy.getCommandManager().executeImmediatelyAsync(player, effective).thenAccept(ran -> {
                if (!ran) {
                    forward(player, effective);
                }
            });
        });
    }

    private static void forward(Player player, String command) {
        if (player.isActive() && player.getCurrentServer().isPresent()) {
            player.spoofChatInput("/" + command);
        }
    }
}
