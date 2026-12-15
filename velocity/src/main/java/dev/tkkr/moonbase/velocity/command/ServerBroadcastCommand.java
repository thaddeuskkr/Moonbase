package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.service.CoordinateService;
import dev.tkkr.moonbase.velocity.service.ItemLinkService;
import dev.tkkr.moonbase.velocity.service.NetworkMessageService;
import dev.tkkr.moonbase.velocity.service.ResponseService;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * {@code /serverbroadcast <server[,server...]> <message>} broadcasts to the players on the named servers, in the same
 * format as {@code /broadcast}.
 */
public final class ServerBroadcastCommand implements SimpleCommand {
    private final Function<String, Optional<String>> servers;
    private final Supplier<List<String>> serverNames;
    private final Publisher messages;
    private final int maxMessageLength;
    private final ResponseService responses;

    public ServerBroadcastCommand(
            ProxyServer proxy,
            NetworkMessageService messages,
            AppConfig.Chat chat,
            ResponseService responses
    ) {
        this(name -> proxy.getServer(name).map(server -> server.getServerInfo().getName()),
                () -> proxy.getAllServers().stream().map(RegisteredServer::getServerInfo)
                        .map(info -> info.getName()).sorted(String.CASE_INSENSITIVE_ORDER).toList(),
                messages::broadcast, chat, responses);
    }

    /** Publishes a server broadcast, as {@link NetworkMessageService#broadcast(CommandSource, List, String)} does. */
    @FunctionalInterface
    interface Publisher {
        CompletionStage<Void> broadcast(CommandSource source, List<String> servers, String content);
    }

    ServerBroadcastCommand(
            Function<String, Optional<String>> servers,
            Supplier<List<String>> serverNames,
            Publisher messages,
            AppConfig.Chat chat,
            ResponseService responses
    ) {
        this.servers = servers;
        this.serverNames = serverNames;
        this.messages = messages;
        this.maxMessageLength = chat.maxMessageLength;
        this.responses = responses;
    }

    @Override
    public void execute(Invocation invocation) {
        String[] args = invocation.arguments();
        String content = args.length < 2 ? "" : String.join(" ", Arrays.asList(args).subList(1, args.length));
        if (content.isBlank() || content.length() > maxMessageLength) {
            invocation.source().sendMessage(responses.message(
                    ResponseKey.SERVER_BROADCAST_USAGE,
                    ResponseService.text("max_length", maxMessageLength)));
            return;
        }
        Set<String> targets = new LinkedHashSet<>();
        for (String requested : args[0].split(",")) {
            if (requested.isEmpty()) {
                continue;
            }
            Optional<String> server = servers.apply(requested);
            if (server.isEmpty()) {
                invocation.source().sendMessage(responses.message(
                        ResponseKey.SERVER_BROADCAST_UNKNOWN_SERVER, ResponseService.text("server", requested)));
                return;
            }
            targets.add(server.get());
        }
        if (targets.isEmpty()) {
            invocation.source().sendMessage(responses.message(
                    ResponseKey.SERVER_BROADCAST_USAGE,
                    ResponseService.text("max_length", maxMessageLength)));
            return;
        }
        messages.broadcast(invocation.source(), List.copyOf(targets), content).exceptionally(error -> {
            Throwable cause = unwrap(error);
            ResponseKey response = cause instanceof ItemLinkService.ItemLinkException
                    ? ResponseKey.FEEDBACK_ITEM_LINK_FAILED
                    : cause instanceof CoordinateService.CoordinateException
                            ? ResponseKey.FEEDBACK_COORDINATE_FAILED
                            : ResponseKey.BROADCAST_FAILED;
            invocation.source().sendMessage(responses.message(response));
            return null;
        });
    }

    /** Suggests server names for the first argument, completing the name after its last comma. */
    @Override
    public List<String> suggest(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length > 1) {
            return List.of();
        }
        String typed = args.length == 0 ? "" : args[0];
        int comma = typed.lastIndexOf(',');
        String listed = typed.substring(0, comma + 1);
        String partial = typed.substring(comma + 1).toLowerCase(Locale.ROOT);
        Set<String> chosen = new LinkedHashSet<>();
        for (String name : listed.split(",")) {
            chosen.add(name.toLowerCase(Locale.ROOT));
        }
        return serverNames.get().stream()
                .filter(name -> !chosen.contains(name.toLowerCase(Locale.ROOT)))
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(partial))
                .map(name -> listed + name)
                .toList();
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException
                || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
