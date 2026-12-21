package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import dev.tkkr.moonbase.utility.ActivityCommands;
import dev.tkkr.moonbase.utility.UtilityDefaults;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.utility.CommandSyntax;
import dev.tkkr.moonbase.utility.CommandRestrictions;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import dev.tkkr.moonbase.utility.UtilityCommands;
import dev.tkkr.moonbase.velocity.command.SyntaxCommands;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.storage.ActivityStore;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

public final class NetworkActivity implements AutoCloseable {
    private static final Set<String> COMMANDS = UtilityCommands.NETWORK_ACTIVITY_COMMANDS;
    private final ProxyServer proxy;
    private final NetworkUtilities network;
    private final ActivityStore activity;
    private final VelocityAccessController access;
    private final ResponseService responses;
    private final BiPredicate<Player, Player> canSee;
    private final Predicate<Player> hidden;
    private final Logger logger;
    private final ScheduledTask checkpoint;
    private volatile boolean enabled;
    private volatile AppConfig.Utilities utilities;
    private volatile CommandRestrictions restrictions;

    public NetworkActivity(ProxyServer proxy, Object plugin, ActivityStore activity,
                           VelocityAccessController access, ResponseService responses,
                           BiPredicate<Player, Player> canSee, Predicate<Player> hidden,
                           Logger logger, AppConfig config, NetworkUtilities network) {
        this.network = network;
        AppConfig.Utilities utilities = config.utilities;
        restrictions = config.commandRestrictions.settings();
        this.utilities = utilities;
        boolean enabled = utilities.enabled;
        this.proxy = proxy;
        this.activity = activity;
        this.access = access;
        this.responses = responses;
        this.canSee = canSee;
        this.hidden = hidden;
        this.logger = logger;
        this.enabled = enabled;
        for (String command : COMMANDS) {
            SimpleCommand handler = new SimpleCommand() {
                @Override
                public void execute(Invocation invocation) {
                    if (invocation.source() instanceof Player player
                            && permitted(player, command, NetworkUtilities.namespaced(invocation.alias()))) {
                        NetworkActivity.this.execute(player, UtilityCommands.canonical(command),
                                invocation.arguments());
                    }
                }

                @Override
                public boolean hasPermission(Invocation invocation) {
                    return invocation.source() instanceof Player player
                            && permitted(player, command, NetworkUtilities.namespaced(invocation.alias()));
                }

                @Override
                public List<String> suggest(Invocation invocation) {
                    return invocation.source() instanceof Player player
                            ? suggestions(player, command, invocation.arguments()) : List.of();
                }
            };
            SyntaxCommands.register(proxy.getCommandManager(), plugin, command, command, handler);
            SyntaxCommands.register(proxy.getCommandManager(), plugin, "moonbase:" + command, command, handler);
        }
        proxy.getAllPlayers().forEach(this::connected);
        checkpoint = proxy.getScheduler().buildTask(plugin, this::flush).delay(Duration.ofSeconds(30))
                .repeat(Duration.ofSeconds(30)).schedule();
    }

    /**
     * Reports whether Moonbase runs {@code command} for {@code player}. The {@code moonbase:} name always belongs to
     * Moonbase; a bare vanilla name, such as {@code list}, belongs to it only on servers that override that command.
     */
    private boolean permitted(Player player, String command, boolean namespaced) {
        String permission = "moonbase.command." + UtilityCommands.canonical(command);
        return enabled && !utilities.settings().disabled(command)
                && (namespaced || NetworkUtilities.overridden(utilities, player, command))
                && access.hasPermission(player, permission, UtilityDefaults.isPublic(permission));
    }

    /** Suggests players {@code player} can see for a player slot, and server names for {@code /playtime}'s second slot. */
    private List<String> suggestions(Player player, String command, String[] args) {
        List<String> typed = args.length == 0 ? List.of() : java.util.Arrays.asList(args).subList(0, args.length - 1);
        String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(java.util.Locale.ROOT);
        CommandSyntax.Slot slot = CommandSyntax.slot(command, typed);
        java.util.stream.Stream<String> values;
        if (slot == null) {
            return List.of();
        } else if (slot.kind() == CommandSyntax.Kind.PLAYER || slot.kind() == CommandSyntax.Kind.TARGET) {
            String canonical = UtilityCommands.canonical(command);
            boolean others = slot.kind() == CommandSyntax.Kind.TARGET || canonical.equals("playtime");
            if (others && !access.hasPermission(player, "moonbase.command." + canonical + ".others")) {
                values = canonical.equals("playtime") ? java.util.stream.Stream.of(player.getUsername())
                        : java.util.stream.Stream.empty();
            } else {
                values = proxy.getAllPlayers().stream().filter(other -> canSee.test(player, other))
                        .map(Player::getUsername).sorted(String.CASE_INSENSITIVE_ORDER);
            }
        } else if (slot.name().startsWith("server")) {
            values = proxy.getAllServers().stream().map(server -> server.getServerInfo().getName()).sorted();
            if (UtilityCommands.canonical(command).equals("playtimetop")) {
                values = java.util.stream.Stream.concat(slot.choices().stream(), values);
            }
        } else {
            values = slot.choices().stream();
        }
        return values.filter(value -> value.toLowerCase(java.util.Locale.ROOT).startsWith(prefix)).toList();
    }

    /** Hands {@code /list} to the player's server when Moonbase does not run it there. */
    @Subscribe
    public void vanillaFallback(CommandExecuteEvent event) {
        if (!event.getResult().isAllowed() || !(event.getCommandSource() instanceof Player player)) {
            return;
        }
        String root = NetworkUtilities.root(event.getCommand());
        if (COMMANDS.contains(root) && NetworkUtilities.vanillaName(root) && !permitted(player, root, false)) {
            event.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
        }
    }

    public void reconfigure(AppConfig config) {
        this.utilities = config.utilities;
        restrictions = config.commandRestrictions.settings();
        this.enabled = utilities.enabled;
    }

    @Subscribe
    public void switched(ServerPostConnectEvent event) {
        connected(event.getPlayer());
    }

    private void connected(Player player) {
        if (proxy.getPlayer(player.getUniqueId()).orElse(null) == player) {
            player.getCurrentServer().ifPresent(connection -> activity.connect(player.getUniqueId(), player.getUsername(),
                    connection.getServerInfo().getName(), player, hidden.test(player)));
        }
    }

    @Subscribe
    public void disconnected(DisconnectEvent event) {
        Player player = event.getPlayer();
        activity.disconnect(player.getUniqueId(), player);
    }

    private void execute(Player player, String command, String[] args) {
        if (command.equals("list")) {
            list(proxy.getAllPlayers(), target -> canSee.test(player, target), messages(player));
        } else if (command.equals("ping")) {
            ping(player, args.length == 0 ? "" : args[0]);
        } else if (command.equals("playtimetop")) {
            ActivityCommands.Messages messages = messages(player);
            ActivityCommands.TopQuery query = ActivityCommands.top(args, messages);
            if (query == null) {
                return;
            }
            int size = utilities.settings().playtimeTopPageSize();
            activity.ranking(query.server(), query.offset(size), size, player.getUniqueId())
                    .whenComplete((ranking, failure) -> {
                        if (failure != null) {
                            logger.warn("Could not read the Moonbase playtime leaderboard", failure);
                            messages.send("storage-read-error", "<red>Moonbase could not read that information. Please "
                                    + "try again or contact an administrator.</red>", Map.of());
                        } else {
                            ActivityCommands.respondTop(ranking, query, size, messages);
                        }
                    });
        } else {
            ActivityCommands.Messages messages = messages(player);
            if (!ActivityCommands.validate(command, args, messages)) {
                return;
            }
            (args.length == 0 ? activity.find(player.getUniqueId()) : activity.find(args[0]))
                    .whenComplete((lookup, failure) -> {
                        if (failure != null) {
                            logger.warn("Could not read Moonbase player activity", failure);
                            messages.send("storage-read-error", "<red>Moonbase could not read that information. Please try "
                                    + "again or contact an administrator.</red>", Map.of());
                            return;
                        }
                        Predicate<UUID> visible = id -> proxy.getPlayer(id).map(target -> canSee.test(player, target))
                                .orElseGet(() -> !lookup.hidden() || access.hasPermission(player, UtilityCommands.VANISH_SEE));
                        var view = lookup == null ? null : lookup.view();
                        if (command.equals("profile")) {
                            ActivityCommands.profile(view, player.getUniqueId(), visible, name -> offers(player, name),
                                    utilities.settings().timezone(), messages, java.time.Instant.now(),
                                    id -> network != null && proxy.getPlayer(id).map(network::away).orElse(false),
                                    id -> network == null ? null : proxy.getPlayer(id).map(network::stats).orElse(null));
                        } else {
                            ActivityCommands.respond(view, player.getUniqueId(), command, args, visible,
                                    access.hasPermission(player, "moonbase.command.playtime.others"),
                                    utilities.settings().timezone(), messages, java.time.Instant.now());
                        }
                    });
        }
    }

    static void list(Iterable<Player> players, Predicate<Player> visible, ActivityCommands.Messages messages) {
        Map<String, List<String>> servers = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Player target : players) {
            if (!visible.test(target)) {
                continue;
            }
            target.getCurrentServer().ifPresent(connection -> servers.computeIfAbsent(
                    connection.getServerInfo().getName(), ignored -> new java.util.ArrayList<>()).add(target.getUsername()));
        }
        int total = servers.values().stream().mapToInt(List::size).sum();
        messages.send("player-list-header", "<gray>There are <count> players online.</gray>",
                Map.of("count", Integer.toString(total)));
        servers.forEach((server, names) -> {
            names.sort(String.CASE_INSENSITIVE_ORDER);
            messages.send("player-list-server", "<green><server></green> <gray>(<count>) · <players></gray>",
                    Map.of("server", server, "count", Integer.toString(names.size()), "players", String.join(", ", names)));
        });
    }

    /** Reports the player's own latency, or another visible player's with {@code moonbase.command.ping.others}. */
    private void ping(Player player, String name) {
        if (name.isEmpty()) {
            player.sendMessage(responses.backend("ping", UtilityCommands.PING,
                    ResponseService.text("ping", Long.toString(player.getPing()))));
            return;
        }
        if (!access.hasPermission(player, "moonbase.command.ping.others")) {
            player.sendMessage(responses.backend("no-permission", "<red>You do not have permission to do that.</red>"));
            return;
        }
        List<Player> matches = matches(player, name);
        if (matches.size() != 1) {
            player.sendMessage(matches.isEmpty()
                    ? responses.backend("target-unavailable", "<red>That player is not online or cannot be targeted.</red>")
                    : responses.backend("target-ambiguous",
                            "<red>More than one player matches <name>. Type more of their name.</red>",
                            ResponseService.text("name", name)));
            return;
        }
        Player target = matches.getFirst();
        if (target == player) {
            player.sendMessage(responses.backend("ping", UtilityCommands.PING,
                    ResponseService.text("ping", Long.toString(player.getPing()))));
        } else {
            player.sendMessage(responses.backend("ping-other", UtilityCommands.PING_OTHER,
                    ResponseService.text("player", target.getUsername()),
                    ResponseService.text("ping", Long.toString(target.getPing()))));
        }
    }

    /** Returns {@code @s}/{@code @p} or the exact visible match, else up to two visible players whose names start with {@code name}. */
    private List<Player> matches(Player viewer, String name) {
        if (name.equalsIgnoreCase("@s") || name.equalsIgnoreCase("@p")) {
            return List.of(viewer);
        }
        Player exact = proxy.getPlayer(name).filter(other -> canSee.test(viewer, other)).orElse(null);
        if (exact != null) {
            return List.of(exact);
        }
        String prefix = name.toLowerCase(java.util.Locale.ROOT);
        return proxy.getAllPlayers().stream().filter(other -> canSee.test(viewer, other)
                && other.getUsername().toLowerCase(java.util.Locale.ROOT).startsWith(prefix)).limit(2).toList();
    }

    private boolean offers(Player player, String name) {
        if (name.equals("afk") && network == null) {
            return false;
        }
        String command = name.equals("message") ? "msg" : name;
        String permission = "moonbase.command." + name;
        return !utilities.settings().disabled(name) && !restrictions.hides(command, List.of("moonbase"), player::hasPermission)
                && access.hasPermission(player, permission, UtilityDefaults.isPublic(permission)
                        || List.of("mail", "message", "ignore").contains(name));
    }

    private ActivityCommands.Messages messages(Player player) {
        return (key, fallback, values) -> {
            if (key.equals("playtime-boards") && !offers(player, "playtimetop")) {
                return;
            }
            player.sendMessage(responses.backend(key, fallback, values.entrySet().stream().map(entry -> {
                if (key.equals("player-list-server") && entry.getKey().equals("players")) {
                    boolean profiles = offers(player, "profile");
                    var names = Component.text();
                    String separator = "";
                    for (String name : entry.getValue().split(", ")) {
                        boolean away = network != null && proxy.getPlayer(name).map(network::away).orElse(false);
                        var label = Component.text(away ? name + " [AFK]" : name);
                        names.append(Component.text(separator)).append(profiles
                                ? label.clickEvent(ClickEvent.runCommand("/profile " + name)) : label);
                        separator = ", ";
                    }
                    return ResponseService.component("players", names.build());
                }
                return ResponseService.text(entry.getKey(), entry.getValue());
            }).toArray(TagResolver[]::new)));
        };
    }

    private void flush() {
        try {
            activity.checkpoint();
        } catch (Exception failure) {
            logger.warn("Could not checkpoint Moonbase player activity", failure);
        }
    }

    @Override
    public void close() {
        checkpoint.cancel();
        COMMANDS.forEach(name -> {
            proxy.getCommandManager().unregister(name);
            proxy.getCommandManager().unregister("moonbase:" + name);
        });
        try {
            activity.close();
        } catch (Exception failure) {
            logger.warn("Could not save Moonbase player activity", failure);
        }
    }
}
