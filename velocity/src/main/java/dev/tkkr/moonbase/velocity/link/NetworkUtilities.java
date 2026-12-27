package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import dev.tkkr.moonbase.core.model.DenialReason;
import dev.tkkr.moonbase.link.BackendActions.Action;
import dev.tkkr.moonbase.link.BackendActions.Type;
import dev.tkkr.moonbase.link.MoonbaseLog;
import dev.tkkr.moonbase.link.BackendActions;
import dev.tkkr.moonbase.link.LinkAuthentication;
import dev.tkkr.moonbase.utility.Gameplay;
import dev.tkkr.moonbase.utility.ClickArguments;
import dev.tkkr.moonbase.utility.CommandSyntax;
import dev.tkkr.moonbase.utility.DirectTeleports;
import dev.tkkr.moonbase.utility.PlayerActivity;
import dev.tkkr.moonbase.utility.PlayerStats;
import dev.tkkr.moonbase.utility.PowerTools;
import dev.tkkr.moonbase.utility.CommandRestrictions;
import dev.tkkr.moonbase.utility.AfkTracker;
import dev.tkkr.moonbase.utility.ActivityCommands;
import dev.tkkr.moonbase.utility.TeleportRequests.Request;
import dev.tkkr.moonbase.utility.TeleportRequests;
import dev.tkkr.moonbase.utility.UtilityCommands.Position;
import dev.tkkr.moonbase.utility.UtilityArguments;
import dev.tkkr.moonbase.utility.UtilityCommands;
import dev.tkkr.moonbase.utility.LandingConfirmations;
import dev.tkkr.moonbase.utility.TravelDialogs;
import dev.tkkr.moonbase.utility.TeleportMenu;
import dev.tkkr.moonbase.utility.DialogActions;
import dev.tkkr.moonbase.utility.DialogSettings;
import dev.tkkr.moonbase.utility.UtilityDefaults;
import dev.tkkr.moonbase.velocity.command.PlayerCommandDispatch;
import dev.tkkr.moonbase.velocity.command.SyntaxCommands;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.service.AsyncFailures;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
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
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

public final class NetworkUtilities implements AutoCloseable {
    private record CrossServerBack(RegisteredServer origin, Position position, ServerConnection arrived,
                                   String destinationToken) {
    }

    private static final Set<String> COMMANDS = UtilityCommands.PROXY_COMMANDS;

    /** Ends a travel teleport that the player's server refused after telling them why, such as a cooldown. */
    private static class Refused extends RuntimeException {
        private Refused() {
            super("Teleport refused", null, false, false);
        }
    }

    /** The backend found no safe landing. Only this exact spot can be confirmed. */
    private static final class Unsafe extends Refused {
        private final Position spot;

        private Unsafe(String reply) {
            spot = Position.decode(reply.substring(BackendActions.UNSAFE.length() + 1));
        }
    }

    /** Ends a teleport between servers that was refused before the switch, carrying the reason to report. */
    private static final class Blocked extends Refused {
        private final Notice notice;

        private Blocked(Notice notice) {
            this.notice = notice;
        }
    }

    /** A switch Moonbase started, so a kick from {@code destination} returns the player to {@code origin}. */
    private record Switch(RegisteredServer origin, RegisteredServer destination,
                          java.util.concurrent.atomic.AtomicBoolean told) {
    }

    private static final Refused REFUSED = new Refused();
    private final LandingConfirmations<Player> confirmations = new LandingConfirmations<>(Clock.systemUTC());
    private static final String BYPASS_CROSS_SERVER = "moonbase.bypass.cross_server";
    private final ProxyServer proxy;
    private final ActivityStore activity;
    private final VelocityAccessController access;
    private final ResponseService responses;
    private final TeleportRequests requests = new TeleportRequests(Clock.systemUTC());
    private final TeleportPreferenceStore preferences;
    private final NetworkVisibility visibility;
    private final BackendRequests backend;
    private final Set<Player> teleporting = ConcurrentHashMap.newKeySet();
    private final Map<Player, CrossServerBack> previousServer = new ConcurrentHashMap<>();
    private final Map<Player, Switch> switching = new ConcurrentHashMap<>();
    private final CrossServerCheck crossServer;
    private final ConfigAuthority authority;
    private record Snapshot(ServerConnection origin, PlayerStats stats, long sampled) { }

    private final Map<UUID, Snapshot> samples = new ConcurrentHashMap<>();
    private final AfkTracker afk = new AfkTracker(Clock.systemUTC());
    private volatile java.util.function.BiConsumer<ServerConnection, String> deathNotice = (connection, message) -> { };
    /** Told when a player vanishes ({@code true}) or reappears, to announce a leave or a join. */
    private volatile java.util.function.BiConsumer<Player, Boolean> visibilityChanged = (player, vanished) -> { };
    private final PlayerStateService states;
    private record SentPreferences(ServerConnection connection, String flags) {}
    private final Map<Player, SentPreferences> sentPreferences = new ConcurrentHashMap<>();
    private final PowerTools powerTools;
    private final PowerToolSync syncedTools = new PowerToolSync();
    private final java.util.concurrent.ExecutorService toolEdits = java.util.concurrent.Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("Moonbase power tools").factory());
    private volatile CommandRestrictions restrictions;
    private volatile AppConfig.Utilities settings;
    private final MoonbaseLog log;
    private final Object plugin;
    /** Messages for players who are joining a server, delivered once they can receive chat again. */
    private final Map<Player, List<Component>> held = new ConcurrentHashMap<>();

    public NetworkUtilities(ProxyServer proxy, Object plugin, VelocityAccessController access,
                            ResponseService responses, AppConfig config, ActivityStore activity,
                            TeleportPreferenceStore preferences, MoonbaseLog log,
                            ConfigAuthority authority,
                            java.nio.file.Path directory, PlayerStateService states) throws java.io.IOException {
        this.states = states;
        powerTools = new PowerTools(directory);
        restrictions = config.commandRestrictions.settings();
        this.log = log;
        crossServer = new CrossServerCheck(() -> this.settings.crossServer(), authority::compatibility, this::ping, Clock.systemUTC());
        this.authority = authority;
        this.plugin = plugin;
        this.proxy = proxy;
        this.activity = activity;
        this.preferences = preferences;
        this.access = access;
        this.responses = responses;
        this.settings = config.utilities;
        backend = new BackendRequests(proxy, LinkAuthentication.secret(System.getenv("MOONBASE_LINK_SECRET")), log);
        visibility = new NetworkVisibility(connection -> authority.limbo(connection.getServerInfo().getName()),
                (connection, hidden) -> backend.request(connection,
                        new Action(Type.VANISH, hidden.toString()), 1500).thenApply(reply -> reply != null),
                (player, hidden) -> {
                    activity.hidden(player.getUniqueId(), hidden);
                    visibilityChanged.accept(player, hidden);
                }, connection -> connection.getPlayer().disconnect(responses.backend("vanish-unconfirmed",
                        "<red>Could not confirm vanish on <server>. Reconnect to stay hidden.</red>",
                        ResponseService.text("server", connection.getServerInfo().getName()))));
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
            boolean destination = !typed.isEmpty() && slot.kind() == CommandSyntax.Kind.TARGET;
            proxy.getAllPlayers().stream().filter(other -> (other != player || destination) && canSee(player, other))
                    .map(Player::getUsername).sorted(String.CASE_INSENSITIVE_ORDER).forEach(values::add);
        }
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }

    public void reconfigure(AppConfig config) {
        settings = config.utilities;
        restrictions = config.commandRestrictions.settings();
        if (!settings.enabled || settings.settings().disabled("afk")) {
            afk.clear();
            sentPreferences.clear();
        }
    }

    public boolean away(Player player) {
        return afk.away(player.getUniqueId());
    }

    public PlayerStats stats(Player player) {
        Snapshot snapshot = samples.get(player.getUniqueId());
        return snapshot != null && snapshot.origin() == player.getCurrentServer().orElse(null)
                && System.nanoTime() - snapshot.sampled() < TimeUnit.SECONDS.toNanos(15) ? snapshot.stats() : null;
    }

    private ActivityCommands.Messages afkMessages(Player player) {
        return (key, fallback, values) -> tell(player, key, fallback, values);
    }

    private void recordInput(Player player) {
        UUID id = player.getUniqueId();
        if (afk.input(id, afkMessages(player))) syncPreferences(id);
    }

    @Subscribe
    public void chatActivity(com.velocitypowered.api.event.player.PlayerChatEvent event) {
        recordInput(event.getPlayer());
    }

    private void sample(ServerConnection connection, String value) {
        Player player = connection.getPlayer();
        UUID id = player.getUniqueId();
        if (!settings.enabled || player.getCurrentServer().orElse(null) != connection
                || proxy.getPlayer(id).orElse(null) != player) {
            return;
        }
        PlayerStats.Sample sample;
        try {
            sample = PlayerStats.Sample.decode(value);
        } catch (IllegalArgumentException malformed) {
            log.warnLimited("invalid-presence", "Moonbase ignored a malformed player activity report.");
            return;
        }
        samples.put(id, new Snapshot(connection, sample.stats(), System.nanoTime()));
        activity.sample(id, player, connection.getServerInfo().getName(), sample.stats());
        // Restore normal mining when an operator revokes permission, and restore tools on a later grant.
        syncPowerTools(player);
        if (!settings.settings().disabled("afk")) {
            int timeout = Gameplay.afkSeconds(states.preferences(id), settings.settings().afkSeconds());
            afk.sample(id, sample.idleMillis(), sample.moved(), timeout, afkMessages(player));
        }
        syncPreferences(id);
    }

    public String teleportStatus(Player player) {
        return preferences.get(player.getUniqueId()).description();
    }

    public boolean hidden(Player player) {
        return visibility.hidden(player);
    }

    public boolean canSee(Player viewer, Player target) {
        return viewer == target || !hidden(target) || access.hasPermission(viewer, UtilityCommands.VANISH_SEE);
    }

    private volatile java.util.function.BiConsumer<ServerConnection, String> advancementNotice = (connection, message) -> { };

    public void onAdvancement(java.util.function.BiConsumer<ServerConnection, String> listener) {
        advancementNotice = listener;
    }

    public void onDeath(java.util.function.BiConsumer<ServerConnection, String> listener) {
        deathNotice = listener;
    }

    /** Sets what announces a player's leave when they vanish and their join when they reappear. */
    public void onVisibilityChange(java.util.function.BiConsumer<Player, Boolean> listener) {
        visibilityChanged = listener;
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
        if (!(event.getCommandSource() instanceof Player player)) return;
        String root = root(event.getCommand());
        if (!root.equals("afk") && !root.equals("moonbase:afk")) {
            recordInput(player);
        }
        if (!event.getResult().isAllowed()) return;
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
        String command = UtilityCommands.canonical(name);
        boolean confirmed = TravelDialogs.personal(command) && TravelDialogs.confirmed(args);
        if (confirmed) args = Arrays.copyOfRange(args, 1, args.length);
        if (!confirmed && (command.equals("back") || command.equals("tpa")) && states.enabled(player.getUniqueId(), "tpconfirm")) {
            confirmTravel(player, command, args);
            return;
        }
        String first = args.length == 0 ? "" : args[0];
        switch (command) {
            case "powertool" -> powerTool(player, String.join(" ", args));
            case "powertooltoggle" -> toolEdits.execute(() -> togglePowerTools(player));
            case "fullbright" -> {
                Boolean requested = UtilityCommands.toggleArgument(args);
                if (args.length > 0 && requested == null) {
                    tell(player, "toggle-usage", "<red>Add on or off, or leave it out to toggle the current setting.</red>");
                } else if (!states.isLoaded(player.getUniqueId())) {
                    player.sendMessage(responses.denial(DenialReason.NOT_READY));
                } else {
                    states.fullbright(player.getUniqueId(), requested).whenComplete((on, error) -> {
                        if (error == null) {
                            toggled(player, command, on);
                        } else {
                            player.sendMessage(responses.denial(DenialReason.STORAGE_UNAVAILABLE));
                        }
                    });
                }
            }
            case "afk" -> {
                UUID id = player.getUniqueId();
                if (afk.command(id, args, afkMessages(player))) syncPreferences(id);
            }
            case "vanish" -> {
                Boolean requested = UtilityCommands.toggleArgument(args);
                if (args.length > 0 && requested == null) {
                    tell(player, "vanish-usage", UtilityCommands.VANISH_USAGE);
                } else {
                    setVanish(player, requested);
                }
            }
            case "tpa", "tpahere" -> request(player, first, command.equals("tpahere"), true);
            case "tpaccept", "tpdeny" -> answer(player, first, command.equals("tpaccept"), confirmed);
            case "tpunsafe" -> confirmLanding(player, args.length == 1 ? first : "");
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
                if (!reserveRequest(player)) {
                    return;
                }
                proxy.getAllPlayers().stream().filter(other -> other != destination && canSee(player, other)
                        && canSee(other, destination) && !teleportDisabled(other))
                        .forEach(other -> requestTo(destination, other, true, false));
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

    public boolean supportsDialogs(Player player) {
        return settings.enabled && settings.settings().menu().enabled()
                && player.getProtocolVersion().getProtocol() >= 771; // Java 1.21.6
    }

    private void confirmTravel(Player player, String command, String... args) {
        confirmTravel(player, TravelDialogs.confirmation(command, args));
    }

    public void confirmTravel(Player player, TravelDialogs.Confirmation confirmation) {
        if (supportsDialogs(player) && !states.enabled(player.getUniqueId(), "textmode")) {
            dialog(player.getCurrentServer().orElse(null), Type.DIALOG, confirmation.page());
        } else {
            tell(player, "travel-confirm", TravelDialogs.CONFIRM, confirmation.values());
        }
    }

    private void request(Player player, String targetName, boolean here, boolean confirm) {
        requestTo(player, target(player, targetName), here, confirm);
    }

    private void requestTo(Player player, Player target, boolean here, boolean confirm) {
        if (target == null || target == player || !canSee(player, target) || !canSee(target, player)) {
            tell(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            return;
        }
        boolean wasHidden = hidden(target);
        var from = player.getCurrentServer().orElse(null);
        var to = target.getCurrentServer().orElse(null);
        BooleanSupplier current = () -> from != null && to != null && player.getCurrentServer().orElse(null) == from
                && target.getCurrentServer().orElse(null) == to && hidden(target) == wasHidden && requestPlayersAvailable(player, target);
        states.allows(target.getUniqueId(), player.getUniqueId(), here ? "summons" : "visits")
                .whenComplete((allowed, error) -> {
                    if (error != null) {
                        if (confirm) tell(player, FAILED);
                    } else if (current.getAsBoolean()) {
                        checkRequest(player, target, here, confirm, allowed, current);
                    } else if (confirm) {
                        tell(player, FAILED);
                    }
                });
    }

    private void checkRequest(Player player, Player target, boolean here, boolean confirm, boolean allowed, BooleanSupplier current) {
        if (!allowed || blocked(target, player, here)) {
            tell(player, "teleport-disabled", "<red><player> has teleportation disabled.</red>",
                    ResponseService.text("player", target.getUsername()));
            return;
        }
        // Refuse a request that could not be completed now, rather than after the other player accepts it.
        Player moving = here ? target : player;
        RegisteredServer toward = server(here ? player : target);
        permit(player, moving, toward)
                .thenCompose(ignored -> preferences.accepts(target.getUniqueId(), player.getUniqueId(), here))
                .whenComplete((automatic, error) -> {
                    if (error == null && current.getAsBoolean()) {
                        sendRequest(player, target, here, confirm, automatic);
                    } else if (confirm) {
                        tell(player, AsyncFailures.unwrap(error) instanceof Blocked blocked ? blocked.notice : FAILED);
                    }
                });
    }

    private boolean reserveRequest(Player player) {
        long wait = requests.reserve(player.getUniqueId(), access.hasPermission(player, TeleportRequests.BYPASS)
                ? 0 : settings.settings().teleport().requestCooldownSeconds());
        if (wait > 0) {
            tell(player, "request-cooldown", TeleportRequests.COOLDOWN, ResponseService.text("seconds", Long.toString(wait)));
        }
        return wait == 0;
    }

    private boolean requestPlayersAvailable(Player requester, Player recipient) {
        return requester.isActive() && recipient.isActive()
                && proxy.getPlayer(requester.getUniqueId()).orElse(null) == requester
                && proxy.getPlayer(recipient.getUniqueId()).orElse(null) == recipient
                && canSee(requester, recipient) && canSee(recipient, requester);
    }

    private void sendRequest(Player player, Player target, boolean here, boolean confirm, boolean automatic) {
        // The compatibility ping may outlive a login, a visibility change or a teleport opt-out.
        if (blocked(target, player, here)) {
            if (confirm) tell(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            return;
        }
        if (confirm && !reserveRequest(player)) {
            return;
        }
        int timeout = settings.settings().teleport().requestTimeoutSeconds();
        Request request = requests.create(player.getUniqueId(), target.getUniqueId(), here, timeout);
        if (automatic && offers(target, "tpauto") && !(here && states.enabled(target.getUniqueId(), "tpconfirm"))
                && preferences.get(target.getUniqueId()).accepts(player.getUniqueId(), here)) {
            completeRequest(target, request, true, true, true);
            return;
        }
        if (confirm) {
            tell(player, "request-sent", "<green>Request sent to <player>.</green>",
                    ResponseService.text("player", target.getUsername()));
            tell(player, "request-cancel-hint", "<gray>To cancel this request, type "
                    + ClickArguments.run("/tpacancel <player>", "/tpacancel", "green") + ".</gray>",
                    ResponseService.text("player", target.getUsername()));
        }
        tell(target, here ? "request-received-here" : "request-received",
                here ? "<yellow><player> has requested that you teleport to them.</yellow>"
                        : "<yellow><player> has requested to teleport to you.</yellow>",
                ResponseService.text("player", player.getUsername()));
        tell(target, "request-accept-hint", "<gray>To teleport, type "
                + ClickArguments.run("/tpaccept <player>", "/tpaccept", "green") + ".</gray>",
                ResponseService.text("player", player.getUsername()));
        tell(target, "request-deny-hint", "<gray>To deny this request, type "
                + ClickArguments.run("/tpdeny <player>", "/tpdeny", "green") + ".</gray>",
                ResponseService.text("player", player.getUsername()));
        tell(target, "request-timeout", "<gray>This request will timeout after <seconds> seconds.</gray>",
                ResponseService.text("seconds", Integer.toString(timeout)));
    }

    private void answer(Player player, String sender, boolean accept, boolean confirmed) {
        List<Request> matches = requests.incoming(player.getUniqueId()).stream()
                .filter(request -> proxy.getPlayer(request.sender()).filter(candidate ->
                        canSee(player, candidate) && (sender.isBlank() || sender.equals("*")
                                || candidate.getUsername().equalsIgnoreCase(sender))).isPresent())
                .toList();
        if (matches.isEmpty()) {
            tell(player, "no-request", "<red>You do not have a pending request.</red>");
            return;
        }
        if (accept && !confirmed && states.enabled(player.getUniqueId(), "tpconfirm")
                && (sender.equals("*") ? matches.stream().anyMatch(Request::here) : matches.getFirst().here())) {
            String target = sender.equals("*") ? sender : proxy.getPlayer(matches.getFirst().sender()).map(Player::getUsername).orElse(null);
            if (target != null) confirmTravel(player, "tpaccept", target);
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
        if (requester == null || !requestPlayersAvailable(requester, recipient)) {
            tell(recipient, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            return false;
        }
        var from = ResponseService.text("player", requester.getUsername());
        var by = ResponseService.text("player", recipient.getUsername());
        if (!accept || blocked(recipient, requester, request.here())) {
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
        acceptedTravel(requester, recipient, moving, destination, null);
        return true;
    }

    private record ConfirmedLanding(ServerConnection origin, ServerConnection target, Position spot) {}

    private void acceptedTravel(Player requester, Player recipient, Player moving, Player destination, ConfirmedLanding confirmed) {
        exclusive(moving, () -> permit(requester, moving, server(destination))
                .thenCompose(checked -> travel(moving, () -> landSafely(requester, moving, destination, confirmed))))
                .whenComplete((success, error) -> {
            if (error == null && Boolean.TRUE.equals(success)) {
                arrived(moving, toPlayer(destination));
            } else if (AsyncFailures.unwrap(error) instanceof Blocked blocked) {
                tell(requester, blocked.notice);
                if (recipient != requester) {
                    tell(recipient, blocked.notice);
                }
            } else if (AsyncFailures.unwrap(error) instanceof Unsafe) {
                tell(destination, "landing-unsafe-to-you",
                        "<red><player> could not teleport to you because there is no safe place to land near you.</red>",
                        ResponseService.text("player", moving.getUsername()));
            } else if (!refused(error)) {
                tell(recipient, "teleport-failed", "<red>Unable to teleport to that destination.</red>");
                tell(requester, "teleport-failed", "<red>Unable to teleport to that destination.</red>");
            }
        });
    }

    private boolean canConfirm(Player player) {
        return settings.enabled && allowed(player, "tpunsafe")
                && !restrictions.hides("moonbase:tpunsafe", List.of("moonbase"), player::hasPermission);
    }

    private void warn(Player player, ServerConnection origin, Runnable retry) {
        if (origin == null || !player.isActive() || player.getCurrentServer().orElse(null) != origin) return;
        tell(player, "landing-unsafe", "<red>That destination is not safe, and there is no safe place to land near it.</red>");
        if (canConfirm(player)) {
            String code = confirmations.offer(player.getUniqueId(), player, () -> {
                if (player.getCurrentServer().orElse(null) == origin) retry.run();
                else tell(player, "landing-expired", LandingConfirmations.EXPIRED);
            });
            tell(player, "landing-override", LandingConfirmations.PROMPT, LandingConfirmations.values(code));
        }
    }

    private void confirmLanding(Player player, String code) {
        if (!canConfirm(player) || !confirmations.confirm(player.getUniqueId(), player, code)) {
            tell(player, "landing-expired", LandingConfirmations.EXPIRED);
        }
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

    private CompletableFuture<Boolean> teleport(Player sender, Player moving, Player destination) {
        return exclusive(moving, () -> transferTo(sender, moving, destination));
    }

    private CompletableFuture<Boolean> transferTo(Player sender, Player moving, Player destination) {
        ServerConnection target = destination.getCurrentServer().orElse(null);
        if (target == null) {
            return CompletableFuture.completedFuture(false);
        }
        return permit(sender, moving, target.getServer()).thenCompose(origin -> transfer(origin, target.getServer(),
                new Action(Type.TELEPORT, destination.getUniqueId().toString()),
                () -> destination.getCurrentServer().orElse(null) == target
                        && canSee(sender, moving) && canSee(sender, destination) && canSee(moving, destination)));
    }

    /**
     * Moves {@code moving} to {@code destination} for an accepted teleport request, with the safe-landing check.
     * Before a server switch, the destination's server says whether anyone could land there, so a refusal does not
     * send the player away and back. The arrival server checks again with the moving player's game mode and flight.
     * Completes with {@link Unsafe} when there was nowhere safe to land.
     */
    private CompletableFuture<Boolean> landSafely(Player requester, Player moving, Player destination, ConfirmedLanding confirmed) {
        Player recipient = moving == requester ? destination : moving;
        return states.allows(recipient.getUniqueId(), requester.getUniqueId(), moving == recipient ? "summons" : "visits")
                .thenCompose(allowed -> allowed ? landIfAllowed(requester, moving, destination, recipient, confirmed)
                        : CompletableFuture.completedFuture(false)).toCompletableFuture();
    }

    private CompletableFuture<Boolean> landIfAllowed(Player requester, Player moving, Player destination,
                                                     Player recipient, ConfirmedLanding confirmed) {
        ServerConnection target = destination.getCurrentServer().orElse(null);
        ServerConnection origin = moving.getCurrentServer().orElse(null);
        if (target == null || origin == null || confirmed != null && (confirmed.target() != target
                || confirmed.origin() != origin || !canConfirm(moving))) {
            return CompletableFuture.completedFuture(false);
        }
        BooleanSupplier valid = () -> destination.getCurrentServer().orElse(null) == target
                && requestPlayersAvailable(requester, recipient) && !blocked(recipient, requester, moving == recipient);
        if (!valid.getAsBoolean()) return CompletableFuture.completedFuture(false);
        String check = confirmed == null ? "check" : confirmed.spot().encode();
        Action arrive = new Action(Type.TELEPORT_SAFE, destination.getUniqueId() + " " + check);
        CompletableFuture<Boolean> result;
        if (origin.getServer().equals(target.getServer())) {
            result = request(origin, arrive).thenApply(NetworkUtilities::landed);
        } else {
            // Check compatibility and the destination before switching. Recheck the exact spot on arrival.
            result = permit(requester, moving, target.getServer()).thenCompose(checked ->
                    request(target, new Action(Type.LANDING, check)).thenCompose(reply ->
                            landed(reply) ? transfer(checked, target.getServer(), arrive, valid)
                                    : CompletableFuture.completedFuture(false)));
        }
        return result.whenComplete((success, error) -> {
            if (AsyncFailures.unwrap(error) instanceof Unsafe unsafe && valid.getAsBoolean()) {
                var current = moving.getCurrentServer().orElse(null);
                if (current != null && current.getServer().equals(origin.getServer())) {
                    warn(moving, current, () -> acceptedTravel(requester, recipient, moving, destination,
                            new ConfirmedLanding(current, target, unsafe.spot)));
                }
            }
        });
    }

    private static boolean landed(String reply) {
        if (reply != null && reply.startsWith(BackendActions.UNSAFE + " ")) throw new Unsafe(reply);
        return reply != null && !BackendActions.UNSAFE.equals(reply);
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
        return AsyncFailures.unwrap(error) instanceof Refused;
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

    private CompletableFuture<Boolean> transfer(ServerConnection origin, RegisteredServer destination, Action action,
                                                BooleanSupplier valid) {
        Player player = origin.getPlayer();
        if (player.getCurrentServer().orElse(null) != origin || !valid.getAsBoolean()) {
            return CompletableFuture.completedFuture(false);
        }
        if (origin.getServer().equals(destination)) {
            return request(origin, action).thenApply(reply -> reply != null);
        }
        return request(origin, new Action(Type.POSITION, "")).thenCompose(encoded -> {
            if (encoded == null || player.getCurrentServer().orElse(null) != origin || !valid.getAsBoolean()) {
                return CompletableFuture.completedFuture(false);
            }
            Position departure = Position.decode(encoded);
            var attempt = new Switch(origin.getServer(), destination, new java.util.concurrent.atomic.AtomicBoolean());
            switching.put(player, attempt);
            return player.createConnectionRequest(destination).connect()
                    .whenComplete((result, error) -> switching.remove(player, attempt)).thenCompose(result -> {
                ServerConnection arrived = player.getCurrentServer().orElse(null);
                if (!result.isSuccessful()) {
                    release(player);
                    // A kick during the switch was already reported when the player was returned to their server.
                    return CompletableFuture.<Boolean>failedFuture(attempt.told().get() ? REFUSED
                            : new Blocked(connectFailed(destination, result.getReasonComponent().orElse(null))));
                }
                if (arrived == null || !arrived.getServer().equals(destination)) {
                    return CompletableFuture.completedFuture(false);
                }
                var move = valid.getAsBoolean() ? request(arrived, action) : CompletableFuture.<String>completedFuture(null);
                return move.handle((token, error) -> error == null ? token : null).thenCompose(token -> {
                    if (player.getCurrentServer().orElse(null) != arrived) return CompletableFuture.completedFuture(false);
                    if (token != null && token.startsWith(BackendActions.UNSAFE + " ")) {
                        // Wait for rollback before offering a retry, so the prompt belongs to the restored connection.
                        return player.createConnectionRequest(origin.getServer()).connect().thenApply(reverted -> {
                            if (reverted.isSuccessful()) throw new Unsafe(token);
                            return false;
                        });
                    }
                    if (token != null && !BackendActions.UNSAFE.equals(token)) {
                        previousServer.put(player, new CrossServerBack(origin.getServer(), departure, arrived, token));
                        return CompletableFuture.completedFuture(true);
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
                tell(player, "coordinate-usage", "<red>Usage: "
                        + ClickArguments.suggest("/tppos ", "/tppos [x y z] [yaw pitch] [world]") + "</red>");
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
        if (command.equals("tp") && args.length == 1 && proxy.getPlayer(args[0]).filter(other -> canSee(player, other)).isEmpty()
                && allowed(player, "tpoffline")) {
            activity.find(args[0]).whenComplete((lookup, failure) -> {
                if (failure != null) {
                    log.warnLimited("activity-read", "Could not read Moonbase player activity: " + failure);
                }
                PlayerActivity.View known = lookup == null ? null : lookup.view();
                if (known != null && offlineView(player, known) != null) {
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
        // /tpall reports each refusal once, rather than once for every player it could not move.
        Set<Notice> reported = command.equals("tpall") ? ConcurrentHashMap.newKeySet() : null;
        DirectTeleports.execute(player, command, args, proxy.getAllPlayers(), name -> target(player, name),
                this::canSee, this::teleportDisabled,
                access.hasPermission(player, "moonbase.command." + command + ".others"),
                (moving, destination) -> finishTeleport(player, moving, teleport(player, moving, destination),
                        toPlayer(destination), command.equals("tpall") ? null
                                : new Notice("teleported-other-to-player", "<green>Teleported <player> to <target>.</green>",
                                        Map.of("player", moving.getUsername(), "target", destination.getUsername())),
                        reported),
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

    private PlayerActivity.View offlineView(Player viewer, PlayerActivity.View known) {
        Player target = proxy.getPlayer(known.id()).orElse(null);
        boolean visible = target == null ? access.hasPermission(viewer, UtilityCommands.VANISH_SEE) : canSee(viewer, target);
        return known.logout(target != null, visible);
    }

    private void offline(Player player, String name, ActivityStore.Lookup lookup) {
        PlayerActivity.View known = lookup == null ? null : lookup.view();
        PlayerActivity.View target = known == null ? null : offlineView(player, known);
        RegisteredServer server = target == null ? null : proxy.getServer(target.server()).orElse(null);
        if (server == null) {
            tell(player, "offline-location-missing", "<red>Unable to find the last known position of <player>.</red>",
                    ResponseService.text("player", target == null ? name : target.name()));
            return;
        }
        Type action = target.hidden() ? Type.TELEPORT_PRIVATE_LOGOUT
                : known.hidden() ? Type.TELEPORT_PUBLIC_LOGOUT : Type.TELEPORT_OFFLINE;
        finishTeleport(player, player, exclusive(player, () -> permit(player, player, server).thenCompose(checked ->
                transfer(checked, server, new Action(action, target.id().toString()),
                        () -> offlineView(player, known) == target))),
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
                        return permit(player, player, back.origin()).thenCompose(checked -> transfer(checked,
                                back.origin(), new Action(Type.TELEPORT_POSITION, back.position().encode()),
                                player::isActive));
                    }
                    return send(player, new Action(Type.BACK, token));
                });
            });
        }), new Notice("teleported-back",
                "<green>Teleported you back to your previous location at <coords> in <world>.</green>", Map.of()), null);
    }

    private void finishTeleport(Player sender, Player moving, CompletableFuture<Boolean> result, Notice arrived,
                                Notice other) {
        finishTeleport(sender, moving, result, arrived, other, null);
    }

    /**
     * Reports how a teleport ended. A refusal between servers goes to {@code sender}, once per distinct reason when
     * {@code reported} collects them.
     */
    private void finishTeleport(Player sender, Player moving, CompletableFuture<Boolean> result, Notice arrived,
                                Notice other, Set<Notice> reported) {
        result.whenComplete((success, error) -> {
            if (error == null && Boolean.TRUE.equals(success)) {
                arrived(moving, arrived);
                if (sender != moving && other != null) {
                    tell(sender, other.key(), other.fallback(), other.values());
                }
            } else if (AsyncFailures.unwrap(error) instanceof Blocked blocked) {
                if (reported == null || reported.add(blocked.notice)) {
                    tell(sender, blocked.notice);
                }
            } else if (!refused(error)) {
                tell(sender, "teleport-failed", "<red>Unable to teleport to that destination.</red>");
            }
        });
    }

    private boolean canUseTools(Player player) {
        return settings.enabled && allowed(player, "powertool")
                && !restrictions.blocks("powertool", List.of("moonbase"), permission -> access.hasPermission(player, permission));
    }

    private void togglePowerTools(Player player) {
        if (!player.isActive() || !settings.enabled || !allowed(player, "powertooltoggle")) {
            return;
        }
        try {
            powerTools.toggle(player.getUniqueId(), (key, fallback, values) -> tell(player, key, fallback, values));
            syncPowerTools(player);
        } catch (java.io.IOException failure) {
            tell(player, "storage-error", "<red>Moonbase could not save that change. Please try again or contact an administrator.</red>");
        }
    }

    private void powerTool(Player player, String input) {
        ServerConnection origin = player.getCurrentServer().orElse(null);
        if (origin == null || !canUseTools(player)) {
            tell(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        request(origin, new Action(Type.HELD_ITEM, "")).whenCompleteAsync((item, error) -> {
            if (!player.isActive() || player.getCurrentServer().orElse(null) != origin || !canUseTools(player)) {
                return;
            }
            if (error != null || item == null) {
                tell(player, "powertool-unavailable", "<red>Could not check your held item on this server.</red>");
                return;
            }
            try {
                powerTools.edit(player.getUniqueId(), item, input,
                        (key, fallback, values) -> tell(player, key, fallback, values));
                syncPowerTools(player);
            } catch (java.io.IOException failure) {
                tell(player, "storage-error", "<red>Moonbase could not save that change. Please try again or contact an administrator.</red>");
            }
        }, toolEdits);
    }

    private void syncPowerTools(Player player) {
        Set<String> items = powerTools.activeForPlayer(player.getUniqueId()).keySet();
        if (!items.isEmpty() && !canUseTools(player)) items = Set.of();
        syncedTools.update(player, items, (connection, value) ->
                request(connection, new Action(Type.POWERTOOL_ITEMS, value)).thenApply(result -> result != null));
    }

    /** A backend may report an item, never supply command text for Velocity to execute. */
    private void usePowerTool(ServerConnection origin, String item) {
        Player player = origin.getPlayer();
        if (!player.isActive() || player.getCurrentServer().orElse(null) != origin) {
            return;
        }
        String command = powerTools.activeForPlayer(player.getUniqueId()).get(item);
        if (command == null || !canUseTools(player)) {
            return;
        }
        PlayerCommandDispatch.run(proxy, player, command, effective -> {
            if (!player.isActive() || player.getCurrentServer().orElse(null) != origin || !canUseTools(player)
                    || !command.equals(powerTools.activeForPlayer(player.getUniqueId()).get(item))) {
                return CompletableFuture.completedFuture(false);
            }
            return request(origin, new Action(Type.POWERTOOL_RUN, effective)).thenApply(reply -> reply != null);
        });
    }

    private void sudo(Player player, String[] args) {
        Player target = args.length > 1 ? target(player, args[0]) : null;
        if (target == null) {
            tell(player, "sudo-usage", "<red>Usage: " + ClickArguments.suggest("/sudo ", "/sudo <player> <command>")
                    + "</red>");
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
        // The target runs it as if they typed it: Velocity's own commands run on the proxy, the rest on their backend.
        var ran = PlayerCommandDispatch.run(proxy, target, command,
                effective -> send(target, new Action(Type.COMMAND, effective)));
        ran.whenComplete((success, error) -> {
            if (error == null && Boolean.TRUE.equals(success)) {
                tell(player, "sudo-dispatched", "<green>Forcing <player> to run: /<command></green>",
                        ResponseService.text("player", target.getUsername()), ResponseService.text("command", dispatched));
            } else {
                tell(player, "sudo-failed", "<red><player>'s server could not run that command.</red>",
                        ResponseService.text("player", target.getUsername()));
            }
        });
    }

    /** Recheck contextual permissions on presence samples and retry failed deliveries on the current connection. */
    public void syncPreferences(UUID id) {
        Player player = proxy.getPlayer(id).orElse(null);
        if (player == null || !player.isActive() || !settings.enabled) return;
        ServerConnection connection = player.getCurrentServer().orElse(null);
        if (connection == null || !authority.reported(connection.getServerInfo().getName())) return;
        boolean bright = states.enabled(id, "fullbright") && allowed(player, "fullbright")
                && !restrictions.blocks("fullbright", List.of("moonbase"), permission -> access.hasPermission(player, permission));
        boolean confirm = states.enabled(id, "tpconfirm");
        boolean coordinates = states.enabled(id, "deathcoords") && allowed(player, "getpos")
                && !restrictions.blocks("moonbase:getpos", List.of("moonbase"), player::hasPermission);
        // Omit unused trailing flags so older encodings retain their meaning.
        String flags = (states.enabled(id, "deaths") ? "1" : "0") + (states.enabled(id, "advancements") ? "1" : "0");
        boolean textMode = !supportsDialogs(player) || states.enabled(id, "textmode");
        boolean away = afk.away(id);
        if (bright || confirm || coordinates || textMode || away) flags += bright ? "1" : "0";
        if (confirm || coordinates || textMode || away) flags += confirm ? "1" : "0";
        if (coordinates || textMode || away) flags += coordinates ? "1" : "0";
        if (textMode || away) flags += textMode ? "1" : "0";
        if (away) flags += "1";
        flags += Gameplay.read(states.preferences(id), key -> key.equals("coordinates")
                ? allowed(player, "getpos") && !restrictions.hides("moonbase:getpos", List.of("moonbase"), player::hasPermission)
                : access.hasPermission(player, Gameplay.permission(key), true),
                access.hasPermission(player, Gameplay.COMBAT_BYPASS)).suffix();
        SentPreferences previous = sentPreferences.get(player);
        if (previous != null && previous.connection() == connection && previous.flags().equals(flags)) return;
        SentPreferences update = new SentPreferences(connection, flags);
        sentPreferences.put(player, update);
        request(connection, new Action(Type.PREFERENCES, flags)).whenComplete((reply, error) -> {
            if (reply == null) sentPreferences.remove(player, update);
        });
    }

    /** Only the current backend knows which homes the selected group has here. */
    public CompletableFuture<List<String>> groupHomeNames(ServerConnection origin, UUID group) {
        if (!settings.enabled || settings.settings().disabled("group") || settings.settings().groupHomeLimit() == 0
                || !authority.reported(origin.getServerInfo().getName())) return CompletableFuture.completedFuture(List.of());
        return backend.request(origin, new Action(Type.GROUP_HOME_NAMES, group.toString()), 1500)
                .thenApply(reply -> reply == null || reply.isEmpty() ? List.of() : List.of(reply.split(",")));
    }

    public void groupHome(Player player, dev.tkkr.moonbase.utility.GroupHome home,
                          Supplier<CompletableFuture<Boolean>> stillMember) {
        groupHome(player, home, stillMember, null);
    }

    private void groupHome(Player player, dev.tkkr.moonbase.utility.GroupHome home,
                           Supplier<CompletableFuture<Boolean>> stillMember, Position confirmed) {
        var origin = player.getCurrentServer().orElse(null);
        if (!settings.enabled || origin == null || !authority.reported(origin.getServerInfo().getName())) {
            tell(player, "group-home-disabled", "<red>Group homes are disabled here.</red>");
            return;
        }
        String check = confirmed == null ? "check" : confirmed.encode();
        Action action = new Action(Type.GROUP_HOME, home.encode() + (home.command().equals("home") ? "\n" + check : ""));
        CompletableFuture<Boolean> result = home.command().equals("home")
                ? travel(player, () -> stillMember.get().thenCompose(allowed -> {
                    if (!allowed || player.getCurrentServer().orElse(null) != origin
                            || confirmed != null && (!canConfirm(player) || !player.hasPermission("moonbase.command.group")
                            || restrictions.blocks("moonbase:group", List.of("moonbase"), player::hasPermission))) {
                        return CompletableFuture.completedFuture(false);
                    }
                    return request(origin, action).thenApply(reply -> {
                        if ("refused".equals(reply)) throw REFUSED;
                        return landed(reply);
                    });
                }))
                : request(origin, action).thenApply(reply -> reply != null);
        result.whenComplete((success, error) -> {
            if (AsyncFailures.unwrap(error) instanceof Unsafe unsafe) {
                warn(player, origin, () -> groupHome(player, home, stillMember, unsafe.spot));
            } else if (!Boolean.TRUE.equals(success) && (error == null || !refused(error))) {
                tell(player, "group-home-missing", "<red>That group home is unavailable.</red>");
            }
        });
    }

    public java.util.concurrent.CompletionStage<Void> dialog(ServerConnection connection, Type type, String value) {
        if (type != Type.DIALOG && type != Type.HOME_MENU) throw new IllegalArgumentException("Expected a menu action");
        if (connection == null || !settings.enabled || connection.getPlayer().getCurrentServer().orElse(null) != connection) {
            return CompletableFuture.completedFuture(null);
        }
        return request(connection, new Action(type, value)).thenAccept(reply -> {
            if (reply == null && connection.getPlayer().getCurrentServer().orElse(null) == connection) {
                tell(connection.getPlayer(), "settings-unavailable", "<yellow>Menu unavailable. Use /moonbase settings text.</yellow>");
            }
        });
    }

    public java.util.concurrent.CompletionStage<dev.tkkr.moonbase.utility.PlayerActivity.Ranking> ranking(
            Player player, String filter, int offset, int limit) {
        return activity.ranking(filter, offset, limit, player.getUniqueId());
    }

    public java.util.concurrent.CompletionStage<String> lastSeen(UUID target) {
        return activity.find(target).thenApply(lookup -> dev.tkkr.moonbase.utility.ActivityCommands.lastSeen(
                lookup == null ? null : lookup.view(), java.time.Instant.now(), settings.settings().timezone()));
    }

    public java.util.concurrent.CompletionStage<String> profileDialog(Player player, String name, UUID friend,
                                                                     java.util.function.Predicate<String> available) {
        var id = player.getUniqueId();
        return (friend != null ? activity.find(friend) : name.isEmpty() ? activity.find(id) : activity.find(name)).thenApply(lookup ->
                dev.tkkr.moonbase.utility.ActivityCommands.profileDialog(settings.settings().menu().label("stats"),
                        lookup == null ? null : lookup.view(), id, friend,
                        target -> proxy.getPlayer(target).map(other -> canSee(player, other))
                                .orElseGet(() -> !lookup.hidden() || access.hasPermission(player, UtilityCommands.VANISH_SEE)),
                        available, settings.settings().timezone(),
                        target -> proxy.getPlayer(target).map(this::away).orElse(false),
                        target -> proxy.getPlayer(target).map(this::stats).orElse(null)));
    }

    public void menu(Player player, java.util.function.Consumer<java.util.List<String>> show) {
        var connection = player.getCurrentServer().orElse(null);
        if (!settings.enabled || connection == null || !authority.reported(connection.getServerInfo().getName())) {
            show.accept(java.util.List.of());
            return;
        }
        request(connection, new Action(Type.MENU, "")).whenComplete((value, error) -> {
            if (player.isActive() && player.getCurrentServer().orElse(null) == connection) {
                show.accept(value == null ? java.util.List.of() : java.util.List.of(value.split(",")));
            }
        });
    }

    public boolean offers(Player player, String command) {
        return settings.enabled && allowed(player, command);
    }

    public String requestTargetName(Player viewer, UUID id) {
        return proxy.getPlayer(id).filter(target -> requestable(viewer, target)).map(Player::getUsername).orElse(null);
    }

    private boolean requestable(Player viewer, Player target) {
        return viewer != target && !hidden(target) && requestPlayersAvailable(viewer, target)
                && target.getCurrentServer().isPresent() && states.isLoaded(target.getUniqueId());
    }

    private boolean selectable(Player viewer, Player target) {
        return requestable(viewer, target) && !teleportDisabled(target);
    }

    public CompletionStage<List<TeleportMenu.Target>> teleportTargets(Player viewer, UUID only, boolean visit, boolean summon) {
        var candidates = (only == null ? proxy.getAllPlayers().stream() : proxy.getPlayer(only).stream())
                .filter(target -> selectable(viewer, target)).toList();
        var origin = viewer.getCurrentServer().orElse(null);
        if (origin == null || candidates.isEmpty()) return CompletableFuture.completedFuture(List.of());
        return states.teleportFilter(viewer.getUniqueId(), candidates.stream().map(Player::getUniqueId).toList())
                .thenCompose(allowed -> {
                    // permit() uses the same direction, protocol and backend rules as a real request.
                    record Candidate(Player player, ServerConnection connection, CompletableFuture<Boolean> visit,
                                     CompletableFuture<Boolean> summon) {}
                    var rows = new ArrayList<Candidate>();
                    var checks = new ArrayList<CompletableFuture<Boolean>>();
                    for (Player target : candidates) {
                        var connection = target.getCurrentServer().orElse(null);
                        if (connection == null) continue;
                        UUID id = target.getUniqueId();
                        var to = visit && allowed.test(id, "visits")
                                ? permit(viewer, viewer, connection.getServer()).handle((ok, error) -> error == null)
                                : CompletableFuture.completedFuture(false);
                        var here = summon && allowed.test(id, "summons")
                                ? permit(viewer, target, origin.getServer()).handle((ok, error) -> error == null)
                                : CompletableFuture.completedFuture(false);
                        rows.add(new Candidate(target, connection, to, here));
                        checks.add(to);
                        checks.add(here);
                    }
                    return CompletableFuture.allOf(checks.toArray(CompletableFuture[]::new)).thenApply(unused -> {
                        var result = new ArrayList<TeleportMenu.Target>();
                        if (viewer.getCurrentServer().orElse(null) != origin) return result;
                        for (Candidate row : rows) {
                            Player player = row.player();
                            if (player.getCurrentServer().orElse(null) != row.connection() || !selectable(viewer, player)) continue;
                            UUID id = player.getUniqueId();
                            boolean to = row.visit().join() && allowed.test(id, "visits");
                            boolean here = row.summon().join() && allowed.test(id, "summons");
                            if (to || here) result.add(new TeleportMenu.Target(id, player.getUsername(), to, here));
                        }
                        return result;
                    });
                });
    }

    public void requestTeleportToPlayer(Player player, UUID target, boolean here) {
        if (offers(player, here ? "tpahere" : "tpa")) requestTo(player, proxy.getPlayer(target).orElse(null), here, true);
    }

    public UUID visibleVisitor(Player viewer, String name) {
        return proxy.getPlayer(name).filter(player -> player.getUsername().equalsIgnoreCase(name) && canSee(viewer, player))
                .map(Player::getUniqueId).orElse(null);
    }

    public Set<UUID> trusted(Player player) {
        return preferences.get(player.getUniqueId()).trusted();
    }

    public java.util.concurrent.CompletionStage<Void> trust(Player player, UUID target, boolean allow) {
        return preferences.trust(player.getUniqueId(), target, allow);
    }

    public java.util.concurrent.CompletionStage<Void> clearFriendTrust(UUID player, UUID target) {
        return preferences.trust(player, target, false).thenCompose(unused -> preferences.trust(target, player, false));
    }

    public boolean setting(Player player, String command) {
        return switch (command) {
            case "vanish" -> hidden(player);
            case "powertooltoggle" -> powerTools.enabled(player.getUniqueId());
            case "tpauto" -> preferences.autoAccept(player.getUniqueId());
            case "tptoggle" -> preferences.allowsTeleport(player.getUniqueId());
            default -> throw new IllegalArgumentException(command);
        };
    }

    public CompletableFuture<Void> setting(Player player, String command, boolean enabled) {
        if (!offers(player, command)) {
            return CompletableFuture.failedFuture(new IllegalStateException("Unavailable control"));
        }
        if (command.equals("vanish")) return setVanish(player, enabled);
        if (command.equals("powertooltoggle")) {
            var origin = player.getCurrentServer().orElse(null);
            return CompletableFuture.runAsync(() -> {
                if (!player.isActive() || player.getCurrentServer().orElse(null) != origin || !offers(player, command)
                        || restrictions.hides("moonbase:" + command, List.of("moonbase"), player::hasPermission)) return;
                try {
                    powerTools.setEnabled(player.getUniqueId(), enabled);
                    syncPowerTools(player);
                } catch (java.io.IOException failure) {
                    throw new java.util.concurrent.CompletionException(failure);
                }
            }, toolEdits);
        }
        return preferences.update(player.getUniqueId(), command.equals("tpauto"), enabled)
                .thenAccept(saved -> {}).toCompletableFuture();
    }

    private CompletableFuture<Void> setVanish(Player player, Boolean requested) {
        UUID id = player.getUniqueId();
        if (proxy.getPlayer(id).orElse(null) != player) return CompletableFuture.completedFuture(null);
        return visibility.set(player, requested).thenAccept(next -> {
            if (!player.isActive() || proxy.getPlayer(id).orElse(null) != player) return;
            if (next == null) {
                tell(player, "vanish-error", "<red>The backend could not update visibility.</red>");
            } else {
                toggled(player, "vanish", next);
            }
        });
    }

    /** Ask the current backend before Velocity starts a transfer, including switches initiated by other plugins. */
    @Subscribe(priority = Short.MIN_VALUE + 1)
    public EventTask checkCombat(ServerPreConnectEvent event) {
        Player player = event.getPlayer();
        ServerConnection origin = player.getCurrentServer().orElse(null);
        if (!event.getResult().isAllowed() || event.getPreviousServer() == null || origin == null
                || !settings.enabled || settings.settings().combatLogSeconds() == 0
                || !authority.reported(origin.getServerInfo().getName())) return null;
        return EventTask.resumeWhenComplete(backend.request(origin, new Action(Type.COMBAT_CHECK, ""), 2000)
                .handle((reply, error) -> {
                    if (!"clear".equals(reply) || player.getCurrentServer().orElse(null) != origin) {
                        event.setResult(ServerPreConnectEvent.ServerResult.denied());
                        if (!"blocked".equals(reply) && player.getCurrentServer().orElse(null) == origin) {
                            tell(player, "combat-unavailable", "<red>Unable to check combat status. Try again shortly.</red>");
                        }
                    }
                    return null;
                }));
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
        if (held.putIfAbsent(player, queue) == null) {
            // A failed plugin-initiated connection fires no later event, so never hold messages indefinitely.
            proxy.getScheduler().buildTask(plugin, () -> release(player, queue)).delay(Duration.ofSeconds(15)).schedule();
        }
    }

    /**
     * Keeps a player Moonbase is moving between servers connected when the destination refuses them partway through
     * the switch. Without this, a client that already left its server for the destination is disconnected.
     */
    @Subscribe(priority = Short.MIN_VALUE + 1)
    public void kickedDuringTeleport(KickedFromServerEvent event) {
        Player player = event.getPlayer();
        Switch attempt = switching.get(player);
        if (attempt == null || !event.getServer().equals(attempt.destination())) {
            return;
        }
        attempt.told().set(true);
        Component message = responses.backend("teleport-kicked",
                "<red>You could not join <destination>, so you stayed on <origin>: <reason></red>",
                ResponseService.text("destination", attempt.destination().getServerInfo().getName()),
                ResponseService.text("origin", attempt.origin().getServerInfo().getName()),
                ResponseService.component("reason", event.getServerKickReason()
                        .orElse(Component.text("the server refused the connection"))));
        RegisteredServer current = server(player);
        event.setResult(attempt.origin().equals(current) ? KickedFromServerEvent.Notify.create(message)
                : KickedFromServerEvent.RedirectPlayer.create(attempt.origin(), message));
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
        if (proxy.getPlayer(player.getUniqueId()).orElse(null) != player) return;
        release(player);
        samples.remove(player.getUniqueId());
        if (event.getPreviousServer() == null) afk.forget(player.getUniqueId());
        boolean vanished = hidden(player);
        syncedTools.remove(player);
        player.getCurrentServer().ifPresent(connection -> {
            boolean linked = settings.enabled && authority.reported(connection.getServerInfo().getName());
            if (linked) {
                syncPreferences(player.getUniqueId());
                syncPowerTools(player);
            }
            visibility.arrived(connection, linked);
        });
        if (vanished && event.getPreviousServer() == null) {
            tell(player, "vanish-joined", UtilityCommands.toggleFallback("vanish-joined"));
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
        Player player = event.getPlayer();
        preferences.load(player.getUniqueId());
        // Vanish before the first server connection, so the network never announces the join.
        visibility.login(player, settings.enabled && !settings.settings().disabled("vanish")
                && access.hasPermission(player, UtilityCommands.VANISH_JOIN));
    }

    /** A linked backend may already have filtered the count and sample before ping passthrough. */
    @Subscribe(priority = Short.MIN_VALUE)
    public void ping(ProxyPingEvent event) {
        Set<UUID> hidden = visibility.hiddenIds();
        if (hidden.isEmpty()) {
            return;
        }
        event.setPing(visiblePing(event.getPing(), proxy.getPlayerCount(), hidden));
    }

    static ServerPing visiblePing(ServerPing original, int online, Set<UUID> hidden) {
        if (original.getPlayers().isEmpty()) {
            return original;
        }
        ServerPing.Builder ping = original.asBuilder();
        int visible = Math.min(ping.getOnlinePlayers(), Math.max(0, online - hidden.size()));
        List<ServerPing.SamplePlayer> sample = ping.getSamplePlayers().stream()
                .filter(player -> player.getId() == null || !hidden.contains(player.getId()))
                .limit(visible).toList();
        return ping.onlinePlayers(visible).clearSamplePlayers().samplePlayers(sample).build();
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void disconnect(DisconnectEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        // A newer connection under the same UUID keeps the cached settings.
        if (proxy.getPlayer(id).filter(current -> current != event.getPlayer()).isEmpty()) {
            preferences.forget(id);
            samples.remove(id);
            afk.forget(id);
            requests.disconnect(id);
        }
        confirmations.clear(id, event.getPlayer());
        visibility.disconnect(event.getPlayer());
        syncedTools.remove(event.getPlayer());
        sentPreferences.remove(event.getPlayer());
        previousServer.remove(event.getPlayer());
        held.remove(event.getPlayer());
    }

    private java.util.function.BiConsumer<Player, DialogActions.Selection> dialogHandler;

    public void dialogHandler(java.util.function.BiConsumer<Player, DialogActions.Selection> handler) {
        dialogHandler = handler;
    }

    private void dialogClick(ServerConnection connection, String value) {
        var selection = DialogActions.Selection.parse(value);
        Player player = connection.getPlayer();
        if (selection == null || !selection.proxy() || !supportsDialogs(player)
                || player.getCurrentServer().orElse(null) != connection) return;
        String section = selection.terminalSection();
        if (section != null && (settings.settings().menu().label(section) == null
                || !DialogSettings.permitted(section, node -> access.hasPermission(player, node, true)))) {
            tell(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        // Homes live on the backend. Only authorize the actual click, never a typed command.
        if ("homes".equals(section)) {
            request(connection, new Action(Type.HOME_ACTION, selection.encode())).thenAccept(reply -> {
                if (reply == null && player.getCurrentServer().orElse(null) == connection) {
                    tell(player, "settings-unavailable", "<yellow>Menu unavailable. Use /moonbase settings text.</yellow>");
                }
            });
            return;
        }
        if (restrictions.blocks(selection.label(), List.of("moonbase"), node -> access.hasPermission(player, node))) {
            tell(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        afk.menuActivity(player.getUniqueId());
        if (selection.chat()) {
            if (dialogHandler != null) dialogHandler.accept(player, selection);
        } else {
            dispatch(player, selection.name(), true, selection.arguments().toArray(String[]::new));
        }
    }

    @Subscribe
    public void onPayload(PluginMessageEvent event) {
        Action reply = backend.receive(event);
        if (reply == null || !(event.getSource() instanceof ServerConnection connection)) return;
        if (reply.type() == Type.DIALOG_CLICK) {
            // Password hashing and verification can be expensive with local storage.
            if (reply.value().indexOf('\n') >= 0) {
                proxy.getScheduler().buildTask(plugin, () -> dialogClick(connection, reply.value())).schedule();
            } else {
                dialogClick(connection, reply.value());
            }
            return;
        }
        if (reply.type() == Type.UNSAFE_LANDING) {
            if (!settings.enabled) return;
            Player player = connection.getPlayer();
            warn(player, connection, () -> request(connection, new Action(Type.CONFIRM_LANDING, reply.value()))
                    .whenComplete((result, error) -> {
                        if (result == null) tell(player, "landing-expired", LandingConfirmations.EXPIRED);
                    }));
            return;
        }
        if (reply.type() == Type.POWERTOOL_USE) {
            usePowerTool(connection, reply.value());
            return;
        }
        if (reply.type() == Type.PRESENCE) {
            sample(connection, reply.value());
            return;
        }
        if (reply.type() == Type.DEATH || reply.type() == Type.ADVANCEMENT) {
            if (connection.getPlayer().getCurrentServer().orElse(null) == connection) {
                (reply.type() == Type.DEATH ? deathNotice : advancementNotice).accept(connection, reply.value());
            }
            return;
        }
    }

    CompletableFuture<Boolean> armSignedCommand(ServerConnection source, dev.tkkr.moonbase.link.SignedCommands.Decision decision) {
        return request(source, new Action(Type.SIGNED_INPUT, dev.tkkr.moonbase.link.SignedCommands.encode(decision)))
                .thenApply(result -> result != null);
    }

    private CompletableFuture<Boolean> send(Player carrier, Action action) {
        ServerConnection connection = carrier.getCurrentServer().orElse(null);
        return connection == null ? CompletableFuture.completedFuture(false)
                : request(connection, action).thenApply(result -> result != null);
    }

    private CompletableFuture<String> request(ServerConnection connection, Action action) {
        return backend.request(connection, action, 5000);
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
            proxy.getPlayer(request.target()).filter(recipient -> canSee(recipient, player))
                    .ifPresent(recipient -> tell(recipient, "request-cancelled-receiver",
                            "<yellow><player> cancelled their teleport request.</yellow>",
                            ResponseService.text("player", player.getUsername())));
        }
    }

    private boolean blocked(Player player, Player requester, boolean here) {
        String key = here ? "summons" : "visits";
        return teleportDisabled(player) || !states.enabled(player.getUniqueId(), key)
                || !states.allowsNow(player.getUniqueId(), requester.getUniqueId(), key);
    }

    private boolean teleportDisabled(Player player) {
        return !preferences.allowsTeleport(player.getUniqueId());
    }

    private void toggle(Player player, String[] args, String command) {
        var toggle = UtilityArguments.TeleportToggle.parse(args);
        if (toggle == null) {
            tell(player, "toggle-usage", "<red>Add on or off, or leave it out to toggle the current setting.</red>");
            return;
        }
        Player target = player;
        if (toggle.player() != null) {
            if (!access.hasPermission(player, "moonbase.command." + command + ".others")) {
                tell(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            target = target(player, toggle.player());
            if (target == null) {
                tell(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
                return;
            }
        }
        Player changed = target;
        preferences.update(changed.getUniqueId(), command.equals("tpauto"), toggle.value()).whenComplete((next, error) -> {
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
        List<Component> queue = held.get(player);
        if (queue != null) {
            synchronized (queue) {
                if (held.get(player) == queue) {
                    queue.add(message);
                    return;
                }
            }
        }
        player.sendMessage(message);
    }

    private static final Notice FAILED = new Notice("teleport-failed", "<red>Unable to teleport to that destination.</red>",
            Map.of());

    private void tell(Player player, Notice notice) {
        tell(player, notice.key(), notice.fallback(), notice.values());
    }

    private static RegisteredServer server(Player player) {
        return player.getCurrentServer().map(ServerConnection::getServer).orElse(null);
    }

    private static String name(RegisteredServer server) {
        return server.getServerInfo().getName();
    }

    /**
     * Returns the exact connection checked for this move. A compatibility ping or landing probe can
     * finish after the player has switched to a server with different rules or client requirements.
     */
    private CompletableFuture<ServerConnection> permit(Player sender, Player moving, RegisteredServer destination) {
        ServerConnection origin = moving.getCurrentServer().orElse(null);
        if (origin == null || destination == null) return CompletableFuture.failedFuture(new Blocked(FAILED));
        if (origin.getServer().equals(destination)) return CompletableFuture.completedFuture(origin);
        String from = name(origin.getServer());
        String to = name(destination);
        boolean bypass = access.hasPermission(sender, BYPASS_CROSS_SERVER);
        return crossServer.check(moving.getProtocolVersion().getProtocol(), from, to, bypass).thenApply(verdict -> {
            if (moving.getCurrentServer().orElse(null) != origin) throw new Blocked(FAILED);
            if (!verdict.allowed()) throw new Blocked(refusal(verdict, moving, from, to));
            return origin;
        });
    }

    /** The message for a refused teleport between servers. Every message accepts the same placeholders. */
    private static Notice refusal(CrossServerCheck.Verdict verdict, Player moving, String origin, String destination) {
        Map<String, String> values = Map.of("player", moving.getUsername(), "origin", origin,
                "destination", destination, "content", String.join(", ", verdict.missing().keySet()));
        return switch (verdict.outcome()) {
            case DISABLED -> new Notice("cross-server-disabled",
                    "<red>Teleports between servers are disabled.</red>", values);
            case OUTGOING -> new Notice("cross-server-outgoing",
                    "<red>Teleports out of <origin> are disabled.</red>", values);
            case INCOMING -> new Notice("cross-server-incoming",
                    "<red><destination> does not accept teleports from other servers.</red>", values);
            case GROUP -> new Notice("cross-server-group",
                    "<red>Teleports from <origin> to <destination> are not allowed.</red>", values);
            case VERSION -> new Notice("cross-server-version",
                    "<red><destination> does not support <player>'s game version, so the teleport was cancelled.</red>",
                    values);
            case CONTENT -> new Notice("cross-server-content",
                    "<red><destination> needs mods that players coming from <origin> may not have (<content>), so the "
                            + "teleport was cancelled.</red>", values);
            case UNKNOWN -> new Notice("cross-server-unknown",
                    "<red>Moonbase cannot confirm that players on <origin> can join <destination>, so the teleport was "
                            + "cancelled.</red>", values);
            case UNAVAILABLE -> new Notice("cross-server-unavailable",
                    "<red><destination> cannot be reached right now.</red>", values);
            case ALLOWED -> throw new IllegalArgumentException("An allowed teleport has no refusal");
        };
    }

    private static Notice connectFailed(RegisteredServer destination, Component reason) {
        String text = reason == null ? "" : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                .plainText().serialize(reason);
        return new Notice("teleport-connect-failed", "<red>Could not connect to <destination>: <reason></red>",
                Map.of("destination", name(destination), "reason",
                        text.isBlank() ? "the connection was refused" : text));
    }

    /** Pings {@code server} as a client of {@code protocol} and completes with the protocol it reports. */
    private CompletableFuture<Integer> ping(String server, int protocol) {
        RegisteredServer registered = proxy.getServer(server).orElse(null);
        if (registered == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("No server named " + server));
        }
        var options = com.velocitypowered.api.proxy.server.PingOptions.builder()
                .version(com.velocitypowered.api.network.ProtocolVersion.getProtocolVersion(protocol))
                .timeout(Duration.ofMillis(2500)).build();
        return registered.ping(options).thenApply(ping -> ping.getVersion().getProtocol());
    }

    private void release(Player player) {
        List<Component> queue = held.get(player);
        if (queue != null) {
            release(player, queue);
        }
    }

    private void release(Player player, List<Component> queue) {
        if (!held.remove(player, queue)) {
            return;
        }
        synchronized (queue) {
            queue.forEach(player::sendMessage);
            queue.clear();
        }
    }

    @Override
    public void close() {
        backend.close();
        COMMANDS.forEach(name -> {
            proxy.getCommandManager().unregister(name);
            proxy.getCommandManager().unregister("moonbase:" + name);
        });
        toolEdits.close();
        preferences.close();
    }
}
