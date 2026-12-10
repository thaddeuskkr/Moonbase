package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import dev.tkkr.moonbase.link.BackendActions.Action;
import dev.tkkr.moonbase.link.BackendActions.Type;
import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.link.BackendActions;
import dev.tkkr.moonbase.link.LinkAuthentication;
import dev.tkkr.moonbase.utility.CommandSyntax;
import dev.tkkr.moonbase.utility.DirectTeleports;
import dev.tkkr.moonbase.utility.PlayerActivity;
import dev.tkkr.moonbase.utility.TeleportRequests.Request;
import dev.tkkr.moonbase.utility.TeleportRequests;
import dev.tkkr.moonbase.utility.UtilityCommands.Position;
import dev.tkkr.moonbase.utility.UtilityCommands;
import dev.tkkr.moonbase.utility.UtilityDefaults;
import dev.tkkr.moonbase.velocity.command.SyntaxCommands;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.storage.ActivityStore;
import dev.tkkr.moonbase.velocity.storage.TeleportPreferenceStore;

import net.kyori.adventure.text.Component;

import java.time.Duration;
import java.util.ArrayList;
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

    /** Ends a travel teleport that the player's server refused after telling them why, such as a cooldown. */
    private static final class Refused extends RuntimeException {
        private Refused() {
            super("Teleport refused", null, false, false);
        }
    }

    private static final Refused REFUSED = new Refused();
    private final ProxyServer proxy;
    private final ActivityStore activity;
    private final VelocityAccessController access;
    private final ResponseService responses;
    private final BackendActions actions;
    private final MinecraftChannelIdentifier channel = MinecraftChannelIdentifier.from(BackendActions.CHANNEL);
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final TeleportRequests requests = new TeleportRequests(Clock.systemUTC());
    private final TeleportPreferenceStore preferences;
    private final Set<UUID> changingVisibility = ConcurrentHashMap.newKeySet();
    private final Set<Player> teleporting = ConcurrentHashMap.newKeySet();
    private final Map<Player, CrossServerBack> previousServer = new ConcurrentHashMap<>();
    private final Set<UUID> hidden = ConcurrentHashMap.newKeySet();
    private volatile AppConfig.Utilities settings;
    private final MoonbaseLog log;
    private final Object plugin;
    /** Messages for players who are joining a server, delivered once they can receive chat again. */
    private final Map<UUID, List<Component>> held = new ConcurrentHashMap<>();

    public NetworkUtilities(ProxyServer proxy, Object plugin, VelocityAccessController access,
                            ResponseService responses, AppConfig.Utilities settings, ActivityStore activity,
                            TeleportPreferenceStore preferences, MoonbaseLog log) {
        this.log = log;
        this.plugin = plugin;
        this.proxy = proxy;
        this.activity = activity;
        this.preferences = preferences;
        this.access = access;
        this.responses = responses;
        this.settings = settings;
        actions = new BackendActions(LinkAuthentication.secret(System.getenv("MOONBASE_LINK_SECRET")), log);
        proxy.getChannelRegistrar().register(channel);
        proxy.getAllPlayers().forEach(player -> preferences.load(player.getUniqueId()));
        for (String name : COMMANDS) {
            SimpleCommand command = new SimpleCommand() {
                @Override
                public void execute(Invocation invocation) {
                    if (invocation.source() instanceof Player player) {
                        dispatch(player, name, namespaced(invocation.alias()), invocation.arguments());
                    }
                }

                @Override
                public boolean hasPermission(Invocation invocation) {
                    return invocation.source() instanceof Player player
                            && allowed(player, name, namespaced(invocation.alias()));
                }

                @Override
                public List<String> suggest(Invocation invocation) {
                    return invocation.source() instanceof Player player
                            ? suggestions(player, name, invocation.arguments()) : List.of();
                }
            };
            SyntaxCommands.register(proxy.getCommandManager(), plugin, name, name, command);
            SyntaxCommands.register(proxy.getCommandManager(), plugin, "moonbase:" + name, name, command);
        }
    }

    /**
     * Suggests the last of {@code args} for {@code name}: players {@code player} can see and the slot's fixed
     * choices. Players for a slot that targets someone else need {@code moonbase.command.<command>.others}.
     */
    private List<String> suggestions(Player player, String name, String[] args) {
        List<String> typed = args.length == 0 ? List.of() : Arrays.asList(args).subList(0, args.length - 1);
        String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        CommandSyntax.Slot slot = CommandSyntax.slot(name, typed);
        if (slot == null) {
            return List.of();
        }
        ArrayList<String> values = new ArrayList<>(slot.choices());
        if (slot.kind() == CommandSyntax.Kind.PLAYER || slot.kind() == CommandSyntax.Kind.TARGET
                && access.hasPermission(player, "moonbase.command." + UtilityCommands.canonical(name) + ".others")) {
            proxy.getAllPlayers().stream().filter(other -> other != player && canSee(player, other))
                    .map(Player::getUsername).sorted(String.CASE_INSENSITIVE_ORDER).forEach(values::add);
        }
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }

    public void reconfigure(AppConfig.Utilities settings) {
        this.settings = settings;
    }

    public boolean hidden(Player player) {
        return hidden.contains(player.getUniqueId());
    }

    public boolean canSee(Player viewer, Player target) {
        return viewer == target || !hidden(target) || access.hasPermission(viewer, "moonbase.vanish.see");
    }

    private boolean allowed(Player player, String name) {
        return allowed(player, name, false);
    }

    /**
     * Reports whether Moonbase runs {@code name} for {@code player}. The {@code moonbase:} name always belongs to
     * Moonbase; a bare vanilla name belongs to it only on servers that override that command.
     */
    private boolean allowed(Player player, String name, boolean namespaced) {
        String permission = "moonbase.command." + UtilityCommands.canonical(name);
        return !settings.settings().disabled(name) && (namespaced || overridden(settings, player, name))
                && access.hasPermission(player, permission, UtilityDefaults.isPublic(permission));
    }

    static boolean namespaced(String alias) {
        return alias != null && alias.toLowerCase(Locale.ROOT).startsWith("moonbase:");
    }

    /** The command name a player typed, lowercased and without a leading slash. */
    static String root(String command) {
        String stripped = command.strip();
        if (stripped.startsWith("/")) {
            stripped = stripped.substring(1);
        }
        int end = stripped.indexOf(' ');
        return (end < 0 ? stripped : stripped.substring(0, end)).toLowerCase(Locale.ROOT);
    }

    static boolean vanillaName(String root) {
        return UtilityCommands.VANILLA_OVERRIDES.contains(root.equals("teleport") ? "tp" : root);
    }

    /**
     * Hands a bare vanilla command name to the player's server when Moonbase does not run it there. Without this,
     * Velocity's own registration rejects vanilla arguments, such as {@code /tp 0 64 0}, before the server sees them.
     */
    @Subscribe
    public void vanillaFallback(CommandExecuteEvent event) {
        if (!event.getResult().isAllowed() || !(event.getCommandSource() instanceof Player player)) {
            return;
        }
        String root = root(event.getCommand());
        if (COMMANDS.contains(root) && vanillaName(root) && !allowed(player, root, false)) {
            event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
        }
    }

    /**
     * Reports whether the proxy should handle {@code name}. A vanilla command name, such as {@code tp} or {@code list},
     * is handled only when the player's current server overrides it; otherwise Velocity forwards the command to that
     * server, where vanilla runs it.
     */
    static boolean overridden(AppConfig.Utilities settings, Player player, String name) {
        String vanilla = name.equals("teleport") ? "tp" : name;
        if (!UtilityCommands.VANILLA_OVERRIDES.contains(vanilla)) {
            return true;
        }
        return settings.enabled && settings.vanillaOverrides(player.getCurrentServer()
                .map(connection -> connection.getServerInfo().getName()).orElse("")).contains(vanilla);
    }

    void dispatch(Player player, String name, boolean namespaced, String[] args) {
        if (!settings.enabled) {
            tell(player, "disabled", "<red>Moonbase utilities are currently unavailable on this server.</red>");
            return;
        }
        if (!allowed(player, name, namespaced)) {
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
                if (!first.isEmpty() && !access.hasPermission(player, "moonbase.command.tpaall.others")) {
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
        int timeout = settings.settings().teleport().requestTimeoutSeconds();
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
        exclusive(moving, () -> travel(moving, () -> transferTo(moving, destination))).whenComplete((success, error) -> {
            if (error == null && Boolean.TRUE.equals(success)) {
                arrived(moving, toPlayer(destination));
            } else if (!refused(error)) {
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
        return exclusive(moving, () -> transferTo(moving, destination));
    }

    private CompletableFuture<Boolean> transferTo(Player moving, Player destination) {
        ServerConnection target = destination.getCurrentServer().orElse(null);
        if (target == null) {
            return CompletableFuture.completedFuture(false);
        }
        return transfer(moving, target.getServer(), new Action(Type.TELEPORT, destination.getUniqueId().toString()),
                () -> destination.getCurrentServer().orElse(null) == target);
    }

    /**
     * Runs a teleport the player asked for with a travel command, such as {@code /back}. Their current server checks
     * the teleport cooldown and runs the warmup, then {@code teleport} moves them and their new server starts the
     * cooldown. Completes with {@link Refused} when the server refused and told the player why.
     */
    private CompletableFuture<Boolean> travel(Player moving, Supplier<CompletableFuture<Boolean>> teleport) {
        var travel = settings.settings().teleport();
        if (travel.delaySeconds() == 0 && travel.cooldownSeconds() == 0) {
            return teleport.get();
        }
        ServerConnection origin = moving.getCurrentServer().orElse(null);
        if (origin == null) {
            return CompletableFuture.completedFuture(false);
        }
        return request(origin, new Action(Type.TRAVEL_START, "")).thenCompose(reply -> {
            if (reply == null) {
                return CompletableFuture.<Boolean>failedFuture(REFUSED);
            }
            if (reply.isEmpty()) {
                return teleport.get();
            }
            String[] warmup = reply.split(" ", 2);
            long millis;
            try {
                millis = Math.clamp(Long.parseLong(warmup[1]), 0, 60_000);
            } catch (RuntimeException malformed) {
                return CompletableFuture.completedFuture(false);
            }
            var confirmed = new CompletableFuture<Boolean>();
            proxy.getScheduler().buildTask(plugin, () -> {
                if (moving.getCurrentServer().orElse(null) != origin) {
                    confirmed.completeExceptionally(REFUSED);
                    return;
                }
                request(origin, new Action(Type.TRAVEL_CHECK, warmup[0]))
                        .thenCompose(valid -> valid == null ? CompletableFuture.<Boolean>failedFuture(REFUSED) : teleport.get())
                        .whenComplete((success, error) -> {
                            if (error == null) {
                                confirmed.complete(success);
                            } else {
                                confirmed.completeExceptionally(error);
                            }
                        });
            }).delay(Duration.ofMillis(millis)).schedule();
            return confirmed;
        }).thenApply(success -> {
            if (Boolean.TRUE.equals(success) && travel.cooldownSeconds() > 0) {
                send(moving, new Action(Type.TRAVEL_DONE, ""));
            }
            return success;
        });
    }

    private static boolean refused(Throwable error) {
        while (error instanceof java.util.concurrent.CompletionException && error.getCause() != null) {
            error = error.getCause();
        }
        return error instanceof Refused;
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
                if (!result.isSuccessful()) {
                    release(player);
                }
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
        if (command.equals("tp") && args.length == 1 && proxy.getPlayer(args[0]).isEmpty()
                && allowed(player, "tpoffline")) {
            activity.find(args[0]).whenComplete((lookup, failure) -> {
                if (failure != null) {
                    log.warnLimited("activity-read", "Could not read Moonbase player activity: " + failure);
                }
                PlayerActivity.View known = lookup == null ? null : lookup.view();
                if (known != null && !known.online() && proxy.getPlayer(known.id()).isEmpty()) {
                    offline(player, args[0], lookup);
                } else {
                    teleportOnline(player, command, args);
                }
            });
            return;
        }
        teleportOnline(player, command, args);
    }

    private void teleportOnline(Player player, String command, String[] args) {
        if (command.equals("tpall")) {
            tell(player, "teleporting-all", "<green>Teleporting all players...</green>");
        }
        DirectTeleports.execute(player, command, args, proxy.getAllPlayers(), name -> target(player, name),
                this::canSee, this::teleportDisabled,
                access.hasPermission(player, "moonbase.command." + command + ".others"),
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
        if (args.length != 1) {
            offline(player, args.length == 0 ? "" : args[0], null);
            return;
        }
        activity.find(args[0]).whenComplete((lookup, failure) -> {
            if (failure != null) {
                log.warnLimited("activity-read", "Could not read Moonbase player activity: " + failure);
                tell(player, "storage-read-error",
                        "<red>Moonbase could not read that information. Please try again or contact an administrator.</red>");
            } else {
                offline(player, args[0], lookup);
            }
        });
    }

    private void offline(Player player, String name, ActivityStore.Lookup lookup) {
        PlayerActivity.View target = lookup == null ? null : lookup.view();
        RegisteredServer server = target == null || target.online() || proxy.getPlayer(target.id()).isPresent()
                ? null : proxy.getServer(target.server()).orElse(null);
        if (server == null) {
            tell(player, "offline-location-missing", "<red>Unable to find the last known position of <player>.</red>",
                    ResponseService.text("player", target == null ? name : target.name()));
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
                return travel(player, () -> {
                    if (player.getCurrentServer().orElse(null) != location) {
                        return CompletableFuture.completedFuture(false);
                    }
                    CrossServerBack back = previousServer.get(player);
                    if (back != null && back.arrived() == location && back.destinationToken().equals(token)) {
                        return transfer(player, back.origin(), new Action(Type.TELEPORT_POSITION, back.position().encode()),
                                player::isActive);
                    }
                    return send(player, new Action(Type.BACK, token));
                });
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
            } else if (!refused(error)) {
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
        if (access.hasPermission(target, "moonbase.sudo.exempt")) {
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
                activity.hidden(id, next);
                toggled(player, "vanish", next);
            }
        });
    }

    /**
     * Holds Moonbase messages while the player joins a server. The client cannot show chat during the join, so a
     * teleport prompt sent then would be lost.
     */
    @Subscribe(priority = Short.MIN_VALUE)
    public void joining(ServerPreConnectEvent event) {
        if (!event.getResult().isAllowed()) {
            return;
        }
        Player player = event.getPlayer();
        List<Component> queue = new ArrayList<>();
        if (held.putIfAbsent(player.getUniqueId(), queue) == null) {
            // A failed plugin-initiated connection fires no later event, so never hold messages indefinitely.
            proxy.getScheduler().buildTask(plugin, () -> release(player, queue)).delay(Duration.ofSeconds(15)).schedule();
        }
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void kicked(KickedFromServerEvent event) {
        if (!(event.getResult() instanceof KickedFromServerEvent.RedirectPlayer)) {
            release(event.getPlayer());
        }
    }

    @Subscribe
    public void switched(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        release(player);
        if (hidden(player)) {
            send(player, new Action(Type.VANISH, "true"));
        }
        var utilities = settings.settings();
        if (event.getPreviousServer() == null && settings.enabled && utilities.motdOnJoin() && !utilities.disabled("motd")) {
            var name = ResponseService.text("name", player.getUsername());
            utilities.motd().forEach(line -> player.sendMessage(
                    net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(line, name)));
        }
    }

    @Subscribe
    public void loggedIn(PostLoginEvent event) {
        preferences.load(event.getPlayer().getUniqueId());
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void disconnect(DisconnectEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        // A newer connection under the same UUID keeps the cached settings.
        if (proxy.getPlayer(id).filter(current -> current != event.getPlayer()).isEmpty()) {
            preferences.forget(id);
        }
        previousServer.remove(event.getPlayer());
        held.remove(id);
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

    CompletableFuture<Boolean> armSignedCommand(Player carrier, dev.tkkr.moonbase.link.SignedCommands.Decision decision) {
        return send(carrier, new Action(Type.SIGNED_INPUT, dev.tkkr.moonbase.link.SignedCommands.encode(decision)));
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
                        + "the same Moonbase version with the same MOONBASE_LINK_SECRET and MOONBASE_PROXY_URL set.");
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

    /** Finds a visible player by exact name, {@code @s}/{@code @p}, or a name prefix that matches only one player. */
    private Player target(Player viewer, String name) {
        if (name.equalsIgnoreCase("@s") || name.equalsIgnoreCase("@p")) {
            return viewer;
        }
        Player exact = proxy.getPlayer(name).filter(player -> canSee(viewer, player)).orElse(null);
        if (exact != null || name.isEmpty()) {
            return exact;
        }
        String prefix = name.toLowerCase(Locale.ROOT);
        List<Player> matches = proxy.getAllPlayers().stream().filter(player -> canSee(viewer, player)
                && player.getUsername().toLowerCase(Locale.ROOT).startsWith(prefix)).limit(2).toList();
        return matches.size() == 1 ? matches.getFirst() : null;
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
            if (!access.hasPermission(player, "moonbase.command." + command + ".others")) {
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
        Player changed = target;
        preferences.update(changed.getUniqueId(), command.equals("tpauto"), requested).whenComplete((next, error) -> {
            if (error != null) {
                log.warnLimited("teleport-preferences", "Could not save Moonbase teleport preferences: " + error);
                tell(player, "storage-error",
                        "<red>Moonbase could not save that change. Please try again or contact an administrator.</red>");
                return;
            }
            toggled(changed, command, next);
            if (changed != player) {
                String key = command + (next ? "-enabled" : "-disabled") + "-other";
                tell(player, key, UtilityCommands.toggleFallback(key), Map.of("player", changed.getUsername()));
            }
        });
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
        deliver(player, responses.backend(key, fallback, tags));
    }

    private void deliver(Player player, Component message) {
        List<Component> queue = held.get(player.getUniqueId());
        if (queue != null) {
            synchronized (queue) {
                if (held.get(player.getUniqueId()) == queue) {
                    queue.add(message);
                    return;
                }
            }
        }
        player.sendMessage(message);
    }

    private void release(Player player) {
        List<Component> queue = held.get(player.getUniqueId());
        if (queue != null) {
            release(player, queue);
        }
    }

    private void release(Player player, List<Component> queue) {
        if (!held.remove(player.getUniqueId(), queue)) {
            return;
        }
        synchronized (queue) {
            queue.forEach(player::sendMessage);
            queue.clear();
        }
    }

    @Override
    public void close() {
        proxy.getChannelRegistrar().unregister(channel);
        COMMANDS.forEach(name -> {
            proxy.getCommandManager().unregister(name);
            proxy.getCommandManager().unregister("moonbase:" + name);
        });
        pending.values().forEach(request -> request.result().complete(null));
        preferences.close();
    }
}
