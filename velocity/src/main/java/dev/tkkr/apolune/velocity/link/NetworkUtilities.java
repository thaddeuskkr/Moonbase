package dev.tkkr.apolune.velocity.link;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import dev.tkkr.apolune.link.BackendActions.Action;
import dev.tkkr.apolune.link.BackendActions.Type;
import dev.tkkr.apolune.link.ApoluneLog;
import dev.tkkr.apolune.link.BackendActions;
import dev.tkkr.apolune.link.LinkAuthentication;
import dev.tkkr.apolune.utility.DirectTeleports;
import dev.tkkr.apolune.utility.PlayerActivity;
import dev.tkkr.apolune.utility.TeleportPreferences;
import dev.tkkr.apolune.utility.TeleportRequests.Request;
import dev.tkkr.apolune.utility.TeleportRequests;
import dev.tkkr.apolune.utility.UtilityCommands.Position;
import dev.tkkr.apolune.utility.UtilityCommands;
import dev.tkkr.apolune.utility.UtilityDefaults;
import dev.tkkr.apolune.velocity.config.AppConfig;
import dev.tkkr.apolune.velocity.integration.VelocityAccessController;
import dev.tkkr.apolune.velocity.service.ResponseService;

import java.io.IOException;
import java.time.Clock;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

public final class NetworkUtilities implements AutoCloseable {
    private record Pending(ServerConnection connection, CompletableFuture<String> result) {
    }

    private record CrossServerBack(RegisteredServer origin, Position position, ServerConnection arrived,
                                   String destinationToken) {
    }

    private static final Set<String> COMMANDS = UtilityCommands.PROXY_COMMANDS;
    private final ProxyServer proxy;
    private final PlayerActivity activity;
    private final VelocityAccessController access;
    private final ResponseService responses;
    private final BackendActions actions;
    private final MinecraftChannelIdentifier channel = MinecraftChannelIdentifier.from(BackendActions.CHANNEL);
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final TeleportRequests requests = new TeleportRequests(Clock.systemUTC());
    private final TeleportPreferences preferences;
    private final Set<UUID> changingVisibility = ConcurrentHashMap.newKeySet();
    private final Set<Player> teleporting = ConcurrentHashMap.newKeySet();
    private final Map<Player, CrossServerBack> previousServer = new ConcurrentHashMap<>();
    private final Set<UUID> hidden = ConcurrentHashMap.newKeySet();
    private volatile AppConfig.Utilities settings;
    private final ApoluneLog log;

    public NetworkUtilities(ProxyServer proxy, Object plugin, VelocityAccessController access,
                            ResponseService responses, AppConfig.Utilities settings, PlayerActivity activity,
                            TeleportPreferences preferences, ApoluneLog log) {
        this.log = log;
        this.proxy = proxy;
        this.activity = activity;
        this.preferences = preferences;
        this.access = access;
        this.responses = responses;
        this.settings = settings;
        actions = new BackendActions(LinkAuthentication.secret(System.getenv("APOLUNE_LINK_SECRET")), log);
        proxy.getChannelRegistrar().register(channel);
        for (String name : COMMANDS) {
            var command = proxy.getCommandManager().metaBuilder(name).aliases("apolune:" + name).plugin(plugin).build();
            proxy.getCommandManager().register(command, new SimpleCommand() {
                @Override
                public void execute(Invocation invocation) {
                    if (invocation.source() instanceof Player player) {
                        dispatch(player, name, invocation.arguments());
                    }
                }

                @Override
                public boolean hasPermission(Invocation invocation) {
                    return invocation.source() instanceof Player player && allowed(player, name);
                }

                @Override
                public List<String> suggest(Invocation invocation) {
                    String canonical = UtilityCommands.canonical(name);
                    if (!(invocation.source() instanceof Player player) || invocation.arguments().length > 1
                            || !(DirectTeleports.COMMANDS.contains(canonical)
                            || Set.of("tpa", "tpahere", "sudo").contains(canonical))) {
                        return List.of();
                    }
                    String prefix = invocation.arguments().length == 0 ? "" : invocation.arguments()[0].toLowerCase(Locale.ROOT);
                    return proxy.getAllPlayers().stream().filter(other -> other != player && canSee(player, other))
                            .map(Player::getUsername).filter(username -> username.toLowerCase(Locale.ROOT).startsWith(prefix))
                            .sorted().toList();
                }
            });
        }
    }

    public void reconfigure(AppConfig.Utilities settings) {
        this.settings = settings;
    }

    public boolean hidden(Player player) {
        return hidden.contains(player.getUniqueId());
    }

    public boolean canSee(Player viewer, Player target) {
        return viewer == target || !hidden(target) || access.hasPermission(viewer, "apolune.vanish.see");
    }

    private boolean allowed(Player player, String name) {
        String permission = "apolune.command." + UtilityCommands.canonical(name);
        return access.hasPermission(player, permission, UtilityDefaults.isPublic(permission));
    }

    void dispatch(Player player, String name, String[] args) {
        if (!settings.enabled) {
            tell(player, "disabled", "<red>Apolune utilities are currently unavailable on this server.</red>");
            return;
        }
        if (!allowed(player, name)) {
            tell(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        String first = args.length == 0 ? "" : args[0];
        String command = UtilityCommands.canonical(name);
        switch (command) {
            case "vanish" -> setVanish(player);
            case "tpa", "tpahere" -> request(player, first, command.equals("tpahere"), true);
            case "tpaccept", "tpdeny" -> answer(player, first, command.equals("tpaccept"));
            case "tpacancel" -> cancel(player, first);
            case "tpaall" -> {
                if (!first.isEmpty() && !access.hasPermission(player, "apolune.command.tpaall.others")) {
                    tell(player, "no-permission", "<red>You do not have permission to do that.</red>");
                    return;
                }
                Player destination = first.isEmpty() ? player : target(player, first);
                if (destination == null) {
                    tell(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
                    return;
                }
                proxy.getAllPlayers().stream().filter(other -> other != destination && canSee(player, other)
                        && canSee(other, destination) && !teleportDisabled(other))
                        .forEach(other -> request(destination, other.getUsername(), true, false));
                tell(player, "request-sent-all", "<green>Teleport request sent to all players...</green>");
            }
            case "tpauto", "tptoggle" -> toggle(player, args, command);
            case "tp", "tpo", "tphere", "tpohere", "tpall" -> direct(player, command, args);
            case "tpoffline" -> offline(player, args);
            case "back" -> back(player);
            case "sudo" -> sudo(player, args);
            default -> throw new IllegalArgumentException("Unknown network command " + name);
        }
    }

    private void request(Player player, String targetName, boolean here, boolean confirm) {
        Player target = target(player, targetName);
        if (target == null || target == player) {
            tell(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            return;
        }
        if (teleportDisabled(target)) {
            tell(player, "teleport-disabled", "<red><player> has teleportation disabled.</red>",
                    ResponseService.text("player", target.getUsername()));
            return;
        }
        int timeout = settings.teleportRequestTimeoutSeconds;
        Request request = requests.create(player.getUniqueId(), target.getUniqueId(), here, timeout);
        if (preferences.autoAccept(target.getUniqueId())) {
            completeRequest(target, request, true, true, true);
            return;
        }
        if (confirm) {
            tell(player, "request-sent", "<green>Request sent to <player>.</green>",
                    ResponseService.text("player", target.getUsername()));
            tell(player, "request-cancel-hint", "<gray>To cancel this request, type /tpacancel.</gray>");
        }
        tell(target, here ? "request-received-here" : "request-received",
                here ? "<yellow><player> has requested that you teleport to them.</yellow>"
                        : "<yellow><player> has requested to teleport to you.</yellow>",
                ResponseService.text("player", player.getUsername()));
        tell(target, "request-accept-hint", "<gray>To teleport, type /tpaccept.</gray>");
        tell(target, "request-deny-hint", "<gray>To deny this request, type /tpdeny.</gray>");
        tell(target, "request-timeout", "<gray>This request will timeout after <seconds> seconds.</gray>",
                ResponseService.text("seconds", Integer.toString(timeout)));
    }

    private void answer(Player player, String sender, boolean accept) {
        List<Request> matches = requests.incoming(player.getUniqueId()).stream()
                .filter(request -> proxy.getPlayer(request.sender()).filter(candidate ->
                        sender.isBlank() || sender.equals("*") || candidate.getUsername().equalsIgnoreCase(sender)).isPresent())
                .toList();
        if (matches.isEmpty()) {
            tell(player, "no-request", "<red>You do not have a pending request.</red>");
            return;
        }
        if (!sender.equals("*")) {
            completeRequest(player, matches.getFirst(), accept, false, true);
            return;
        }
        long answered = matches.stream().filter(request -> completeRequest(player, request, accept, false, false)).count();
        var count = ResponseService.text("count", Long.toString(answered));
        if (accept) {
            tell(player, "request-accepted-all", "<green>Accepted <count> pending teleport request(s).</green>", count);
        } else {
            tell(player, "request-denied-all", "<yellow>Denied <count> pending teleport request(s).</yellow>", count);
        }
    }

    /**
     * Answers a request, telling the requester and, when {@code confirm} is set, the recipient. Returns whether
     * the request was still pending and its requester still available.
     */
    private boolean completeRequest(Player recipient, Request request, boolean accept, boolean automatic,
                                    boolean confirm) {
        if (!requests.take(request)) {
            return false;
        }
        Player requester = proxy.getPlayer(request.sender()).orElse(null);
        if (requester == null || !canSee(requester, recipient)) {
            tell(recipient, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            return false;
        }
        var from = ResponseService.text("player", requester.getUsername());
        var by = ResponseService.text("player", recipient.getUsername());
        if (!accept || teleportDisabled(recipient)) {
            if (confirm) {
                tell(recipient, "request-denied", "<yellow>Teleport request denied.</yellow>");
            }
            tell(requester, "request-denied-sender", "<yellow><player> denied your teleport request.</yellow>", by);
            return true;
        }
        if (automatic) {
            tell(recipient, "request-accepted-auto",
                    "<green>Automatically accepted a teleport request from <player>.</green>", from);
            tell(requester, "request-accepted-sender-auto",
                    "<green><player> accepted your teleport request automatically.</green>", by);
        } else {
            if (confirm) {
                tell(recipient, "request-accepted", "<green>Teleport request accepted.</green>");
            }
            tell(requester, "request-accepted-sender", "<green><player> accepted your teleport request.</green>", by);
        }
        Player moving = request.here() ? recipient : requester;
        Player destination = request.here() ? requester : recipient;
        teleport(moving, destination).whenComplete((success, error) -> {
            if (error == null && Boolean.TRUE.equals(success)) {
                arrived(moving, toPlayer(destination));
            } else {
                tell(recipient, "teleport-failed", "<red>Unable to teleport to that destination.</red>");
                tell(requester, "teleport-failed", "<red>Unable to teleport to that destination.</red>");
            }
        });
        return true;
    }

    /** A configurable {@code backend} response with its fallback and placeholders. */
    private record Notice(String key, String fallback, Map<String, String> values) {
    }

    private static Notice toPlayer(Player destination) {
        return new Notice("teleported-to-player", "<green>Teleported you to <player>.</green>",
                Map.of("player", destination.getUsername()));
    }

    /** Tells a player where they arrived, adding {@code <coords>} and {@code <world>} from their new backend. */
    private CompletableFuture<Void> arrived(Player moving, Notice notice) {
        CompletableFuture<String> position = moving.getCurrentServer()
                .map(connection -> request(connection, new Action(Type.POSITION, "")))
                .orElse(CompletableFuture.completedFuture(null));
        return position.handle((encoded, error) -> {
            Map<String, String> values = new HashMap<>(Map.of("coords", "an unknown position", "world", "an unknown world"));
            if (error == null && encoded != null) {
                try {
                    values.putAll(UtilityCommands.place(Position.decode(encoded)));
                } catch (IllegalArgumentException malformed) {
                    // Keep the unknown-position placeholders.
                }
            }
            values.putAll(notice.values());
            tell(moving, notice.key(), notice.fallback(), values);
            return null;
        });
    }

    private CompletableFuture<Boolean> teleport(Player moving, Player destination) {
        return exclusive(moving, () -> {
            ServerConnection target = destination.getCurrentServer().orElse(null);
            if (target == null) {
                return CompletableFuture.completedFuture(false);
            }
            return transfer(moving, target.getServer(), new Action(Type.TELEPORT, destination.getUniqueId().toString()),
                    () -> destination.getCurrentServer().orElse(null) == target);
        });
    }

    private CompletableFuture<Boolean> exclusive(Player player, Supplier<CompletableFuture<Boolean>> operation) {
        if (!teleporting.add(player)) {
            return CompletableFuture.completedFuture(false);
        }
        try {
            return operation.get().whenComplete((ignored, error) -> teleporting.remove(player));
        } catch (RuntimeException error) {
            teleporting.remove(player);
            return CompletableFuture.failedFuture(error);
        }
    }

    private CompletableFuture<Boolean> transfer(Player player, RegisteredServer destination, Action action,
                                                BooleanSupplier valid) {
        ServerConnection origin = player.getCurrentServer().orElse(null);
        if (origin == null || !valid.getAsBoolean()) {
            return CompletableFuture.completedFuture(false);
        }
        if (origin.getServer().equals(destination)) {
            return send(player, action);
        }
        return request(origin, new Action(Type.POSITION, "")).thenCompose(encoded -> {
            if (encoded == null || player.getCurrentServer().orElse(null) != origin || !valid.getAsBoolean()) {
                return CompletableFuture.completedFuture(false);
            }
            Position departure = Position.decode(encoded);
            return player.createConnectionRequest(destination).connect().thenCompose(result -> {
                ServerConnection arrived = player.getCurrentServer().orElse(null);
                if (!result.isSuccessful() || arrived == null || !arrived.getServer().equals(destination)) {
                    return CompletableFuture.completedFuture(false);
                }
                var move = valid.getAsBoolean() ? request(arrived, action) : CompletableFuture.<String>completedFuture(null);
                return move.handle((token, error) -> error == null ? token : null).thenCompose(token -> {
                    if (token != null && player.getCurrentServer().orElse(null) == arrived) {
                        previousServer.put(player, new CrossServerBack(origin.getServer(), departure, arrived, token));
                        return CompletableFuture.completedFuture(true);
                    }
                    if (player.getCurrentServer().orElse(null) != arrived) {
                        return CompletableFuture.completedFuture(false);
                    }
                    return player.createConnectionRequest(origin.getServer()).connect().handle((reverted, error) -> false);
                });
            });
        });
    }

    private void direct(Player player, String command, String[] args) {
        if (command.equals("tp") && args.length >= 3) {
            if (!allowed(player, "tppos")) {
                tell(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            if (args.length > 6 || Arrays.stream(args).anyMatch(argument -> argument.length() > 128)) {
                tell(player, "coordinate-usage", "<red>Usage: /tppos [x y z] [yaw pitch] [world]</red>");
                return;
            }
            exclusive(player, () -> send(player, new Action(Type.TELEPORT_COORDINATES, String.join(" ", args))))
                    .whenComplete((handled, error) -> {
                        if (error != null || !Boolean.TRUE.equals(handled)) {
                            tell(player, "teleport-failed", "<red>Unable to teleport to that destination.</red>");
                        }
                    });
            return;
        }
        PlayerActivity.View known = command.equals("tp") && args.length == 1 ? activity.find(args[0]) : null;
        if (known != null && !known.online() && proxy.getPlayer(known.id()).isEmpty() && allowed(player, "tpoffline")) {
            offline(player, args);
            return;
        }
        if (command.equals("tpall")) {
            tell(player, "teleporting-all", "<green>Teleporting all players...</green>");
        }
        DirectTeleports.execute(player, command, args, proxy.getAllPlayers(), name -> target(player, name),
                this::canSee, this::teleportDisabled,
                access.hasPermission(player, "apolune.command." + command + ".others"),
                (moving, destination) -> finishTeleport(player, moving, teleport(moving, destination), toPlayer(destination),
                        command.equals("tpall") ? null
                                : new Notice("teleported-other-to-player", "<green>Teleported <player> to <target>.</green>",
                                        Map.of("player", moving.getUsername(), "target", destination.getUsername()))),
                reason -> {
                    switch (reason) {
                        case USAGE -> tell(player, "direct-teleport-usage",
                                "<red>Name the destination player and, for commands that move someone else, the player to move.</red>");
                        case NO_PERMISSION -> tell(player, "no-permission", "<red>You do not have permission to do that.</red>");
                        case UNAVAILABLE -> tell(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
                    }
                });
    }

    private void offline(Player player, String[] args) {
        PlayerActivity.View target = args.length == 1 ? activity.find(args[0]) : null;
        RegisteredServer server = target == null || target.online() || proxy.getPlayer(target.id()).isPresent()
                ? null : proxy.getServer(target.server()).orElse(null);
        if (server == null) {
            tell(player, "offline-location-missing", "<red>Unable to find the last known position of <player>.</red>",
                    ResponseService.text("player", target == null ? (args.length == 0 ? "" : args[0]) : target.name()));
            return;
        }
        finishTeleport(player, player, exclusive(player, () -> transfer(player, server,
                new Action(Type.TELEPORT_OFFLINE, target.id().toString()), () -> proxy.getPlayer(target.id()).isEmpty())),
                new Notice("teleported-offline",
                        "<green>Teleported you to <player>'s logout location at <coords> in <world>.</green>",
                        Map.of("player", target.name())), null);
    }

    private void back(Player player) {
        finishTeleport(player, player, exclusive(player, () -> {
            ServerConnection location = player.getCurrentServer().orElse(null);
            if (location == null) {
                return CompletableFuture.completedFuture(false);
            }
            return request(location, new Action(Type.PREVIOUS, "")).thenCompose(token -> {
                if (token == null || token.isEmpty() || player.getCurrentServer().orElse(null) != location) {
                    return CompletableFuture.completedFuture(false);
                }
                CrossServerBack back = previousServer.get(player);
                if (back != null && back.arrived() == location && back.destinationToken().equals(token)) {
                    return transfer(player, back.origin(), new Action(Type.TELEPORT_POSITION, back.position().encode()),
                            player::isActive);
                }
                return send(player, new Action(Type.BACK, token));
            });
        }), new Notice("teleported-back",
                "<green>Teleported you back to your previous location at <coords> in <world>.</green>", Map.of()), null);
    }

    private void finishTeleport(Player sender, Player moving, CompletableFuture<Boolean> result, Notice arrived,
                                Notice other) {
        result.whenComplete((success, error) -> {
            if (error == null && Boolean.TRUE.equals(success)) {
                arrived(moving, arrived);
                if (sender != moving && other != null) {
                    tell(sender, other.key(), other.fallback(), other.values());
                }
            } else {
                tell(sender, "teleport-failed", "<red>Unable to teleport to that destination.</red>");
            }
        });
    }

    private void sudo(Player player, String[] args) {
        Player target = args.length > 1 ? target(player, args[0]) : null;
        if (target == null) {
            tell(player, "sudo-usage", "<red>Usage: /sudo <player> <command></red>");
            return;
        }
        String command = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        String root = command.split(" ", 2)[0].toLowerCase(Locale.ROOT);
        if (root.isBlank() || root.equals("sudo") || root.endsWith(":sudo") || root.startsWith("c:")) {
            tell(player, "sudo-invalid", "<red>Enter a command that the player's current server can run.</red>");
            return;
        }
        if (access.hasPermission(target, "apolune.sudo.exempt")) {
            tell(player, "sudo-exempt", "<red>You cannot sudo <player>.</red>",
                    ResponseService.text("player", target.getUsername()));
            return;
        }
        String dispatched = command;
        send(target, new Action(Type.COMMAND, command)).whenComplete((success, error) -> {
            if (error == null && Boolean.TRUE.equals(success)) {
                tell(player, "sudo-dispatched", "<green>Forcing <player> to run: /<command></green>",
                        ResponseService.text("player", target.getUsername()), ResponseService.text("command", dispatched));
            } else {
                tell(player, "sudo-failed", "<red><player>'s server could not run that command.</red>",
                        ResponseService.text("player", target.getUsername()));
            }
        });
    }

    private void setVanish(Player player) {
        UUID id = player.getUniqueId();
        if (!changingVisibility.add(id)) {
            return;
        }
        boolean next = hidden.add(id);
        if (!next) {
            hidden.remove(id);
        }
        send(player, new Action(Type.VANISH, Boolean.toString(next))).whenComplete((success, error) -> {
            changingVisibility.remove(id);
            if (!player.isActive()) {
                return;
            }
            if (error != null || !Boolean.TRUE.equals(success)) {
                if (next) {
                    hidden.remove(id);
                } else {
                    hidden.add(id);
                }
                tell(player, "vanish-error", "<red>The backend could not update visibility.</red>");
            } else {
                toggled(player, "vanish", next);
            }
        });
    }

    @Subscribe
    public void switched(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        if (hidden(player)) {
            send(player, new Action(Type.VANISH, "true"));
        }
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void disconnect(DisconnectEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        previousServer.remove(event.getPlayer());
        hidden.remove(id);
        requests.disconnect(id);
    }

    @Subscribe
    public void onPayload(PluginMessageEvent event) {
        if (!channel.equals(event.getIdentifier())) {
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection connection)) {
            return;
        }
        Action reply = actions.decode(connection.getPlayer().getUniqueId(), event.getData(), true);
        if (reply == null) {
            return;
        }
        Pending sent = pending.get(reply.request());
        if (sent != null && sent.connection() == connection && pending.remove(reply.request(), sent)) {
            sent.result().complete(reply.type() == Type.SUCCESS ? reply.value() : null);
        }
    }

    CompletableFuture<Boolean> armSignedCommand(Player carrier, dev.tkkr.apolune.link.SignedCommands.Decision decision) {
        return send(carrier, new Action(Type.SIGNED_INPUT, dev.tkkr.apolune.link.SignedCommands.encode(decision)));
    }

    private CompletableFuture<Boolean> send(Player carrier, Action action) {
        ServerConnection connection = carrier.getCurrentServer().orElse(null);
        return connection == null ? CompletableFuture.completedFuture(false)
                : request(connection, action).thenApply(result -> result != null);
    }

    private CompletableFuture<String> request(ServerConnection connection, Action action) {
        var result = new CompletableFuture<String>();
        Pending waiting = new Pending(connection, result);
        pending.put(action.request(), waiting);
        String server = connection.getServerInfo().getName();
        result.orTimeout(5, TimeUnit.SECONDS).whenComplete((success, error) -> {
            pending.remove(action.request(), waiting);
            if (error instanceof java.util.concurrent.TimeoutException && connection.getPlayer().isActive()) {
                log.warnLimited("timeout-" + server, "Backend \"" + server + "\" did not answer a " + action.type()
                        + " action for " + connection.getPlayer().getUsername() + " within 5 seconds. Check that it runs "
                        + "the same Apolune version with the same APOLUNE_LINK_SECRET and APOLUNE_PROXY_URL set.");
            }
        });
        try {
            if (!connection.sendPluginMessage(channel, actions.encode(connection.getPlayer().getUniqueId(), action))) {
                log.warnLimited("unsent-" + server, "Could not send a " + action.type() + " action to backend \""
                        + server + "\" for " + connection.getPlayer().getUsername() + ".");
                result.complete(null);
            }
        } catch (RuntimeException failure) {
            log.warnLimited("encode-" + action.type(), "Could not send a " + action.type() + " action to backend \""
                    + server + "\": " + failure.getMessage());
            result.completeExceptionally(failure);
        }
        return result;
    }

    private Player target(Player viewer, String name) {
        return proxy.getPlayer(name).filter(player -> canSee(viewer, player)).orElse(null);
    }

    private void cancel(Player player, String name) {
        Player target = name.isEmpty() ? null : target(player, name);
        if (!name.isEmpty() && target == null) {
            tell(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            return;
        }
        List<Request> cancelled = requests.cancel(player.getUniqueId(), target == null ? null : target.getUniqueId());
        if (cancelled.isEmpty()) {
            tell(player, "no-request", "<red>You do not have a pending request.</red>");
            return;
        }
        if (target == null) {
            tell(player, "request-cancelled-all", "<yellow>All outstanding teleport requests cancelled.</yellow>");
        } else {
            tell(player, "request-cancelled-specific", "<yellow>Outstanding teleport request with <player> cancelled.</yellow>",
                    ResponseService.text("player", target.getUsername()));
        }
        for (Request request : cancelled) {
            proxy.getPlayer(request.target()).ifPresent(recipient -> tell(recipient, "request-cancelled-receiver",
                    "<yellow><player> cancelled their teleport request.</yellow>",
                    ResponseService.text("player", player.getUsername())));
        }
    }

    private boolean teleportDisabled(Player player) {
        return !preferences.allowsTeleport(player.getUniqueId());
    }

    private void toggle(Player player, String[] args, String command) {
        String value = args.length == 0 ? "" : args[0];
        Player target = player;
        if (!value.isEmpty() && !"on".equalsIgnoreCase(value) && !"off".equalsIgnoreCase(value)) {
            if (!access.hasPermission(player, "apolune.command." + command + ".others")) {
                tell(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            target = target(player, value);
            if (target == null) {
                tell(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
                return;
            }
            value = args.length < 2 ? "" : args[1];
        }
        if (!value.isEmpty() && !value.equalsIgnoreCase("on") && !value.equalsIgnoreCase("off")) {
            tell(player, "toggle-usage", "<red>Add on or off, or leave it out to toggle the current setting.</red>");
            return;
        }
        Boolean requested = value.isEmpty() ? null : Boolean.valueOf(value.equalsIgnoreCase("on"));
        try {
            boolean next = preferences.update(target.getUniqueId(), command.equals("tpauto"), requested);
            toggled(target, command, next);
            if (target != player) {
                String key = command + (next ? "-enabled" : "-disabled") + "-other";
                tell(player, key, UtilityCommands.toggleFallback(key), Map.of("player", target.getUsername()));
            }
        } catch (IOException error) {
            tell(player, "storage-error", "<red>Apolune could not save that change. Please try again or contact an administrator.</red>");
        }
    }

    private void toggled(Player player, String name, boolean enabled) {
        String key = name + (enabled ? "-enabled" : "-disabled");
        tell(player, key, UtilityCommands.toggleFallback(key), ResponseService.text("player", player.getUsername()));
    }

    private void tell(Player player, String key, String fallback, Map<String, String> values) {
        tell(player, key, fallback, values.entrySet().stream()
                .map(value -> ResponseService.text(value.getKey(), value.getValue()))
                .toArray(net.kyori.adventure.text.minimessage.tag.resolver.TagResolver[]::new));
    }

    private void tell(Player player, String key, String fallback, net.kyori.adventure.text.minimessage.tag.resolver.TagResolver... tags) {
        player.sendMessage(responses.backend(key, fallback, tags));
    }

    @Override
    public void close() {
        proxy.getChannelRegistrar().unregister(channel);
        COMMANDS.forEach(name -> {
            proxy.getCommandManager().unregister(name);
            proxy.getCommandManager().unregister("apolune:" + name);
        });
        pending.values().forEach(request -> request.result().complete(null));
    }
}
