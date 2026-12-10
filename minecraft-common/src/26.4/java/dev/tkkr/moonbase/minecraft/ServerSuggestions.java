package dev.tkkr.moonbase.minecraft;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ServerPlayerSuggestionContext;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSetSupplier;
import net.minecraft.commands.suggestions.SuggestionProviders;

import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

/**
 * Builds a suggestion provider that the client resolves by asking the server. Since 26.4 the command tree accepts
 * only providers wrapped as a {@code CustomSuggestion}; a plain Brigadier lambda fails the server load.
 */
final class ServerSuggestions {
    private ServerSuggestions() {
    }

    static SuggestionProvider<CommandSourceStack> of(
            BiFunction<CommandSourceStack, SuggestionsBuilder, CompletableFuture<Suggestions>> suggestions) {
        // The server computes suggestions against a player's suggestion context rather than a command source.
        return SuggestionProviders.serverOnly((server, context, builder) -> {
            CommandSourceStack source = context.getSource() instanceof PermissionSetSupplier supplier
                    ? CommandChecks.source(supplier) : null;
            return source != null ? suggestions.apply(source, builder) : builder.buildFuture();
        });
    }

    /**
     * Suggests vanilla's completions of {@code command} for {@code source}. Since 26.4 vanilla arguments parse only
     * inside the server's suggestion tree, so only a player gets suggestions.
     */
    static CompletableFuture<Suggestions> vanilla(CommandDispatcher<CommandSourceStack> dispatcher,
                                                  CommandSourceStack source, String command) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            return Suggestions.empty();
        }
        return source.getServer().getCommands().suggestionBox()
                .parse(command, new ServerPlayerSuggestionContext(player)).computeSuggestions();
    }
}
