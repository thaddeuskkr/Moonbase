package dev.tkkr.moonbase.minecraft;

import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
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
        return SuggestionProviders.serverOnly((server, context, builder) ->
                context.getSource() instanceof CommandSourceStack source
                        ? suggestions.apply(source, builder)
                        : builder.buildFuture());
    }
}
