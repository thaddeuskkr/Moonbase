package dev.tkkr.moonbase.minecraft;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;

import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

/** Builds a suggestion provider that the client resolves by asking the server. */
final class ServerSuggestions {
    private ServerSuggestions() {
    }

    static SuggestionProvider<CommandSourceStack> of(
            BiFunction<CommandSourceStack, SuggestionsBuilder, CompletableFuture<Suggestions>> suggestions) {
        return (context, builder) -> suggestions.apply(context.getSource(), builder);
    }

    /** Suggests vanilla's completions of {@code command} for {@code source}. */
    static CompletableFuture<Suggestions> vanilla(CommandDispatcher<CommandSourceStack> dispatcher,
                                                  CommandSourceStack source, String command) {
        return dispatcher.getCompletionSuggestions(dispatcher.parse(command, source));
    }
}
