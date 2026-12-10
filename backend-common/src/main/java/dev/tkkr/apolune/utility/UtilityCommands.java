package dev.tkkr.apolune.utility;

import dev.tkkr.apolune.link.BackendSettings;
import dev.tkkr.apolune.link.BackendActions.Type;

import java.io.IOException;
import java.time.Clock;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import dev.tkkr.apolune.utility.TeleportRequests.Request;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UtilityCommands<P> {
    public static final Set<String> PROXY_COMMANDS = Set.of(
            "tpa", "tpahere", "tpaall", "tpaccept", "tpyes", "tpdeny", "tpno", "tpacancel", "tpcancel",
            "tpauto", "tptoggle", "tp", "teleport", "tele", "tp2p", "call", "tpask", "tpo", "tphere", "tpohere",
            "tpall", "tpoffline", "back", "sudo", "vanish");
    public static final Set<String> NETWORK_ACTIVITY_COMMANDS = Set.of("playtime", "seen", "list", "ping", "whois");
    public static final List<String> COMMANDS = List.of(
            "tpa", "tpahere", "tpaall", "tpaccept", "tpyes", "tpdeny", "tpno", "tpacancel", "tpcancel", "tpauto",
            "tptoggle", "tp", "teleport", "tele", "tp2p", "call", "tpask", "tpo", "tphere", "tpohere", "tpall",
            "tpoffline", "tppos", "jump", "j", "bottom",
            "home", "sethome", "delhome", "renamehome", "homes", "warp", "setwarp", "delwarp", "warps", "warpinfo",
            "spawn", "setspawn", "back", "world", "sudo", "invsee", "vanish", "unlimited",
            "fly", "flyspeed", "walkspeed", "speed", "heal", "feed", "repair", "extinguish", "ext", "invuln", "god",
            "enderchest", "ec", "workbench", "wb", "anvil", "grindstone", "stonecutter", "cartographytable",
            "smithingtable", "loom", "wastebin", "disposal", "top", "near", "bed", "rules", "motd",
            "playtime", "seen", "list", "ping", "whois", "depth", "compass", "getpos", "rest", "hat",
            "more", "item", "give", "itemdb", "itemname", "itemlore", "enchant", "exp", "clearinventory", "ci",
            "gamemode", "time", "weather", "day", "night", "serverinfo");

    public static List<String> backendCommands(boolean networked) {
        if (!networked) {
            return java.util.stream.Stream.concat(COMMANDS.stream(), ChatCommandNames.COMMANDS.stream()).toList();
        }
        return COMMANDS.stream().filter(name -> !PROXY_COMMANDS.contains(name)
                && !NETWORK_ACTIVITY_COMMANDS.contains(name)).toList();
    }

    public record Position(String world, double x, double y, double z, float yaw, float pitch) {
        public Position {
            if (world == null || world.isBlank() || world.chars().anyMatch(Character::isWhitespace)
                    || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
                throw new IllegalArgumentException("Invalid position");
            }
        }

        public String encode() {
            return String.join(" ", world, Double.toString(x), Double.toString(y), Double.toString(z),
                    Float.toString(yaw), Float.toString(pitch));
        }

        public static Position decode(String serialized) {
            String[] fields = serialized.split(" ");
            if (fields.length != 6) {
                throw new IllegalArgumentException("Invalid position");
            }
            return new Position(fields[0], Double.parseDouble(fields[1]), Double.parseDouble(fields[2]),
                    Double.parseDouble(fields[3]), Float.parseFloat(fields[4]), Float.parseFloat(fields[5]));
        }
    }

    public record Previous(UUID token, Position position) {
    }

    public interface Platform<P> {
        UUID id(P player);
        String name(P player);
        P find(String name);
        P find(UUID id);
        List<P> players();
        boolean allowed(P player, String permission);
        Position position(P player);
        boolean teleport(P player, Position position);
        Position spawn(P player);
        Position world(P player, String name, boolean findSafeLanding);
        Position bed(P player);
        Position top(P player);
        Position bottom(P player);
        Position jump(P player);
        int ping(P player);
        int seaLevel(P player);
        int experienceLevel(P player);
        long time(P player);
        String itemId(P player, String input);
        boolean operation(P player, String command, String[] args);
        boolean gameplay(P player, String command, float value);
        /** Reports whether a toggled ability, {@code fly} or {@code invuln}, is currently active. */
        boolean ability(P player, String ability);
        /**
         * Returns the current display value of a setting a command is about to change, or null when it has none:
         * {@code walkspeed} and {@code flyspeed} on the 0–10 command scale, {@code gamemode}, {@code weather}
         * ({@code clear}, {@code rain}, or {@code thunder}), the held item's custom {@code itemname},
         * {@code itemlore:<line>}, and {@code enchant:<id>} as the held item's level.
         */
        String current(P player, String setting);
        boolean command(P player, String command);
        void inventory(P viewer, P target);
        String eligibleUnlimitedItem(P player, String name);
        boolean vanish(P player);
        boolean canSee(P viewer, P target);
        void message(P player, String prefix, String template, Map<String, String> values);
    }

    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9_-]{1,32}");

    /** A configurable response: its {@code backend} message key, standalone fallback, and placeholders. */
    private record Feedback(String key, String fallback, Map<String, String> values) {
        private Feedback(String key, String fallback) {
            this(key, fallback, Map.of());
        }
    }

    private static final Feedback BED_MISSING = new Feedback("bed-missing",
            "<red>Your bed is either unset, missing or blocked.</red>");
    private static final Feedback TELEPORTED_BED = new Feedback("teleported-bed",
            "<green>Teleported you to your bed at <coords> in <world>.</green>");
    private static final Feedback SPAWN_MISSING = new Feedback("spawn-missing",
            "<red>This server's spawn could not be found.</red>");
    private static final Feedback TELEPORTED_SPAWN = new Feedback("teleported-spawn",
            "<green>Teleported you to spawn at <coords> in <world>.</green>");
    private static final Map<String, String> TOGGLES = Map.ofEntries(
            Map.entry("vanish-enabled", "<green>You are now invisible to other players.</green>"),
            Map.entry("vanish-disabled", "<yellow>You are no longer invisible to other players.</yellow>"),
            Map.entry("tpauto-enabled", "<green>You are now automatically approving teleport requests.</green>"),
            Map.entry("tpauto-disabled", "<yellow>You are no longer automatically approving teleport requests.</yellow>"),
            Map.entry("tpauto-enabled-other", "<green><player> is now automatically approving teleport requests.</green>"),
            Map.entry("tpauto-disabled-other",
                    "<yellow><player> is no longer automatically approving teleport requests.</yellow>"),
            Map.entry("tptoggle-enabled", "<green>You will now receive teleport requests.</green>"),
            Map.entry("tptoggle-disabled", "<yellow>You will no longer receive teleport requests.</yellow>"),
            Map.entry("tptoggle-enabled-other", "<green><player> will now receive teleport requests.</green>"),
            Map.entry("tptoggle-disabled-other", "<yellow><player> will no longer receive teleport requests.</yellow>"),
            Map.entry("fly-enabled", "<green>Set fly mode enabled for <player>.</green>"),
            Map.entry("fly-disabled", "<yellow>Set fly mode disabled for <player>.</yellow>"),
            Map.entry("invuln-enabled", "<green>God mode enabled for <player>.</green>"),
            Map.entry("invuln-disabled", "<yellow>God mode disabled for <player>.</yellow>"));

    /** Standalone fallback for a toggle's {@code <name>-enabled} or {@code <name>-disabled} message. */
    public static String toggleFallback(String key) {
        return TOGGLES.get(key);
    }

    /** Placeholders for a destination: {@code <coords>} as x, y, z to one decimal place, and {@code <world>}. */
    public static Map<String, String> place(Position position) {
        return Map.of("coords", String.format(Locale.ROOT, "%.1f, %.1f, %.1f", position.x(), position.y(), position.z()),
                "world", position.world());
    }

    private static Map<String, String> with(Map<String, String> first, Map<String, String> second) {
        var merged = new HashMap<>(first);
        merged.putAll(second);
        return Map.copyOf(merged);
    }
    private static final Pattern FIRST_WORD = Pattern.compile("^/?([^ ]+)");
    private final Platform<P> platform;
    private final Supplier<BackendSettings> settings;
    private final UtilityLocations locations;
    private final TeleportRequests requests;
    private final PlayerActivity activity;
    private final LogoutPositions logout;
    private final java.util.function.Consumer<String> logger;
    private final Map<UUID, Previous> previous = new HashMap<>();
    private final TeleportPreferences preferences;
    private final Map<UUID, java.util.Set<String>> unlimited = new HashMap<>();

    public UtilityCommands(Platform<P> platform, Supplier<BackendSettings> settings,
                           java.nio.file.Path directory, boolean networked, Clock clock,
                           java.util.function.Consumer<String> logger) throws IOException {
        this.platform = platform;
        this.settings = settings;
        locations = new UtilityLocations(directory.resolve("locations.properties"));
        activity = networked ? null : new PlayerActivity(directory.resolve("player-activity.properties"), clock);
        logout = new LogoutPositions(directory.resolve("logout-positions"));
        preferences = networked ? null : new TeleportPreferences(directory.resolve("teleport-preferences.properties"));
        this.logger = logger;
        this.requests = new TeleportRequests(clock);
    }

    public void execute(P player, String alias, String[] args) {
        String command = canonical(alias);
        if (!settings.get().utilitiesEnabled()) {
            respond(player, "disabled", "<red>Apolune utilities are currently unavailable on this server.</red>");
            return;
        }
        if (!allowed(player, command)) {
            respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        String first = args.length == 0 ? "" : args[0];
        try {
            switch (command) {
                case "tpa", "tpahere" -> request(player, first, command.equals("tpahere"), true);
                case "tpaccept", "tpdeny" -> answer(player, first, command.equals("tpaccept"));
                case "tpaall" -> {
                    if (!first.isEmpty() && !platform.allowed(player, "apolune.command.tpaall.others")) {
                        respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                        return;
                    }
                    P destination = first.isEmpty() ? player : target(player, first);
                    if (destination != null) {
                        platform.players().stream().filter(other -> !platform.id(other).equals(platform.id(destination))
                                && platform.canSee(player, other) && platform.canSee(other, destination)
                                && !teleportDisabled(other))
                                .forEach(other -> request(destination, platform.name(other), true, false));
                        respond(player, "request-sent-all", "<green>Teleport request sent to all players...</green>");
                    }
                }
                case "tpacancel" -> cancel(player, first);
                case "tpauto", "tptoggle" -> toggle(player, args, command);
                case "tp", "tpo", "tphere", "tpohere", "tpall" -> direct(player, command, args);
                case "tppos" -> coordinates(player, args);
                case "tpoffline" -> offline(player, args);
                case "home", "sethome", "delhome", "homes", "renamehome" -> location(player, command, args, true);
                case "warp", "setwarp", "delwarp", "warps", "warpinfo" -> location(player, command, args, false);
                case "setspawn" -> save(player, "spawn", new Feedback("spawn-set",
                        "<green>Spawn location set to <coords> in <world>.</green>"));
                case "spawn" -> spawn(player, args);
                case "back" -> move(player, previous(player) == null ? null : previous(player).position(),
                        new Feedback("back-missing", "<red>You have no previous location to return to.</red>"),
                        new Feedback("teleported-back",
                                "<green>Teleported you back to your previous location at <coords> in <world>.</green>"));
                case "world" -> move(player, platform.world(player, first, true),
                        new Feedback("world-missing", "<red>That world does not exist or has no safe place to land.</red>"),
                        new Feedback("teleported-world", "<green>Teleported you to <world> at <coords>.</green>"));
                case "bed" -> move(player, platform.bed(player), BED_MISSING, TELEPORTED_BED);
                case "top" -> move(player, platform.top(player),
                        new Feedback("top-missing", "<red>There is no safe block to stand on above you.</red>"),
                        new Feedback("teleported-top",
                                "<green>Teleported you to the highest block above you at <coords>.</green>"));
                case "bottom" -> move(player, platform.bottom(player),
                        new Feedback("bottom-missing", "<red>There is no safe place to stand below you.</red>"),
                        new Feedback("teleported-bottom",
                                "<green>Teleported you to the lowest safe place below you at <coords>.</green>"));
                case "jump" -> move(player, platform.jump(player),
                        new Feedback("jump-missing", "<red>There is no block in your line of sight to jump to.</red>"),
                        new Feedback("teleported-jump",
                                "<green>Teleported you to the block you were looking at, landing at <coords>.</green>"));
                case "playtime", "seen", "whois" -> activity(player, command, args);
                case "list" -> list(player);
                case "ping" -> respond(player, "ping", "<gray>Pong! Your latency is <ping> ms.</gray>",
                        Map.of("ping", Integer.toString(platform.ping(player))));
                case "compass", "depth", "getpos" -> positionInfo(player, command, first);
                case "itemdb" -> itemInfo(player, first);
                case "give" -> give(player, args);
                case "exp" -> experience(player, args);
                case "item", "more", "hat", "rest", "gamemode", "time", "weather", "day", "night", "serverinfo",
                        "itemname", "itemlore", "enchant", "clearinventory" -> operation(player, command, args);
                case "near" -> nearby(player);
                case "rules", "motd" -> respond(player, command, "<gray>No " + command + " have been configured.</gray>");
                case "flyspeed", "walkspeed", "speed" -> speed(player, command, args);
                case "fly", "heal", "feed", "repair", "extinguish", "invuln" -> gameplay(player, command, 0);
                case "enderchest", "workbench", "anvil", "grindstone", "stonecutter", "cartographytable",
                        "smithingtable", "loom", "wastebin" -> openMenu(player, command);
                case "sudo" -> sudo(player, args);
                case "invsee" -> {
                    P target = target(player, first);
                    if (target != null) {
                        platform.inventory(player, target);
                    }
                }
                case "vanish" -> toggled(player, "vanish", platform.vanish(player));
                case "unlimited" -> unlimited(player, first);
                default -> throw new IllegalArgumentException("Unknown utility " + command);
            }
        } catch (IOException failure) {
            respond(player, "storage-error", "<red>Apolune could not save that change. Please try again or contact an administrator.</red>");
        }
    }

    public UUID recordPrevious(P player, Position position) {
        UUID token = UUID.randomUUID();
        previous.put(platform.id(player), new Previous(token, position));
        return token;
    }

    public Previous previous(P player) {
        return previous.get(platform.id(player));
    }

    public UUID teleport(P player, Position destination) {
        if (destination == null) {
            return null;
        }
        Position original = platform.position(player);
        return platform.teleport(player, destination) ? recordPrevious(player, original) : null;
    }

    public UUID teleportOffline(P player, UUID offline) throws IOException {
        return platform.find(offline) == null ? teleport(player, logout.read(offline)) : null;
    }

    public String teleportAction(P player, Type type, String value) {
        try {
            UUID token;
            switch (type) {
                case POSITION -> {
                    return platform.position(player).encode();
                }
                case PREVIOUS -> {
                    Previous saved = previous(player);
                    return saved == null ? "" : saved.token().toString();
                }
                case TELEPORT -> {
                    P target = platform.find(UUID.fromString(value));
                    token = target == null ? null : teleport(player, platform.position(target));
                }
                case TELEPORT_POSITION -> token = teleport(player, Position.decode(value));
                case TELEPORT_COORDINATES -> {
                    coordinates(player, value.split(" "));
                    return "";
                }
                case TELEPORT_OFFLINE -> token = teleportOffline(player, UUID.fromString(value));
                case BACK -> {
                    Previous saved = previous(player);
                    token = saved != null && saved.token().toString().equals(value) ? teleport(player, saved.position()) : null;
                }
                default -> {
                    return null;
                }
            }
            return token == null ? null : token.toString();
        } catch (IOException failure) {
            logger.accept("Could not read Apolune logout position: " + failure.getMessage());
            return null;
        }
    }

    public void connected(P player) {
        if (activity != null) {
            activity.connect(platform.id(player), platform.name(player), "local", player);
        }
    }

    public void disconnected(P player) {
        UUID id = platform.id(player);
        if (activity != null) {
            activity.disconnect(id, player);
        }
        try {
            logout.write(id, platform.position(player));
        } catch (IOException failure) {
            logger.accept("Could not store Apolune logout position for " + id + ": " + failure.getMessage());
        }
        requests.disconnect(id);
        previous.remove(id);
        unlimited.remove(id);
    }

    public void checkpointActivity() {
        if (activity != null) {
            try {
                activity.flush();
            } catch (IOException failure) {
                logger.accept("Could not checkpoint Apolune player activity: " + failure.getMessage());
            }
        }
    }

    public void close() {
        if (activity != null) {
            try {
                activity.close();
            } catch (IOException failure) {
                logger.accept("Could not save Apolune player activity: " + failure.getMessage());
            }
        }
    }

    public boolean isUnlimited(P player, String item) {
        Set<String> enabled = unlimited.get(platform.id(player));
        return enabled != null && enabled.contains(item) && settings.get().utilitiesEnabled() && allowed(player, "unlimited");
    }

    private void unlimited(P player, String argument) {
        java.util.Set<String> items = unlimited.computeIfAbsent(platform.id(player), ignored -> new java.util.TreeSet<>());
        if (argument.equalsIgnoreCase("clear")) {
            items.clear();
            respond(player, "unlimited-cleared", "<yellow>Cleared all of your unlimited items.</yellow>");
            return;
        }
        if (argument.equalsIgnoreCase("list")) {
            respond(player, "unlimited-list", "<gray>Unlimited items: <items></gray>",
                    Map.of("items", String.join(", ", items)));
            return;
        }
        String item = platform.eligibleUnlimitedItem(player, argument);
        if (item == null) {
            respond(player, "unlimited-usage", "<red>Hold a placeable block or use /unlimited <item|list|clear>.</red>");
            return;
        }
        boolean next = items.add(item);
        if (!next) {
            items.remove(item);
        }
        Map<String, String> values = Map.of("item", item, "player", platform.name(player));
        if (next) {
            respond(player, "unlimited-enabled", "<green>Giving unlimited amount of <item> to <player>.</green>", values);
        } else {
            respond(player, "unlimited-disabled", "<yellow>Disabled unlimited placing of <item> for <player>.</yellow>", values);
        }
    }

    private void request(P player, String name, boolean here, boolean confirm) {
        P recipient = target(player, name);
        if (recipient == null) {
            return;
        }
        UUID senderId = platform.id(player);
        UUID targetId = platform.id(recipient);
        if (senderId.equals(targetId)) {
            respond(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            return;
        }
        if (teleportDisabled(recipient)) {
            respond(player, "teleport-disabled", "<red><player> has teleportation disabled.</red>",
                    Map.of("player", platform.name(recipient)));
            return;
        }
        int timeout = settings.get().teleportRequestTimeoutSeconds();
        Request request = requests.create(senderId, targetId, here, timeout);
        if (preferences.autoAccept(targetId)) {
            finish(recipient, request, true, true, true);
            return;
        }
        if (confirm) {
            respond(player, "request-sent", "<green>Request sent to <player>.</green>",
                    Map.of("player", platform.name(recipient)));
            respond(player, "request-cancel-hint", "<gray>To cancel this request, type /tpacancel.</gray>");
        }
        respond(recipient, here ? "request-received-here" : "request-received",
                here ? "<yellow><player> has requested that you teleport to them.</yellow>"
                        : "<yellow><player> has requested to teleport to you.</yellow>",
                Map.of("player", platform.name(player)));
        respond(recipient, "request-accept-hint", "<gray>To teleport, type /tpaccept.</gray>");
        respond(recipient, "request-deny-hint", "<gray>To deny this request, type /tpdeny.</gray>");
        respond(recipient, "request-timeout", "<gray>This request will timeout after <seconds> seconds.</gray>",
                Map.of("seconds", Integer.toString(timeout)));
    }

    private void answer(P player, String sender, boolean accept) {
        List<Request> incoming = requests.incoming(platform.id(player)).stream()
                .filter(request -> {
                    P found = platform.find(request.sender());
                    return found != null && (sender.isEmpty() || sender.equals("*")
                            || platform.name(found).equalsIgnoreCase(sender));
                }).toList();
        if (incoming.isEmpty()) {
            respond(player, "no-request", "<red>You do not have a pending request.</red>");
            return;
        }
        if (!sender.equals("*")) {
            finish(player, incoming.getFirst(), accept, false, true);
            return;
        }
        long answered = incoming.stream().filter(request -> finish(player, request, accept, false, false)).count();
        Map<String, String> count = Map.of("count", Long.toString(answered));
        if (accept) {
            respond(player, "request-accepted-all", "<green>Accepted <count> pending teleport request(s).</green>", count);
        } else {
            respond(player, "request-denied-all", "<yellow>Denied <count> pending teleport request(s).</yellow>", count);
        }
    }

    /**
     * Answers a request, telling the requester and, when {@code confirm} is set, the recipient. Returns whether
     * the request was still pending and its requester still available.
     */
    private boolean finish(P recipient, Request request, boolean accept, boolean automatic, boolean confirm) {
        if (!requests.take(request)) {
            return false;
        }
        P requester = platform.find(request.sender());
        if (requester == null || !platform.canSee(requester, recipient)) {
            respond(recipient, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            return false;
        }
        Map<String, String> from = Map.of("player", platform.name(requester));
        Map<String, String> by = Map.of("player", platform.name(recipient));
        if (!accept || teleportDisabled(recipient)) {
            if (confirm) {
                respond(recipient, "request-denied", "<yellow>Teleport request denied.</yellow>");
            }
            respond(requester, "request-denied-sender", "<yellow><player> denied your teleport request.</yellow>", by);
            return true;
        }
        if (automatic) {
            respond(recipient, "request-accepted-auto",
                    "<green>Automatically accepted a teleport request from <player>.</green>", from);
            respond(requester, "request-accepted-sender-auto",
                    "<green><player> accepted your teleport request automatically.</green>", by);
        } else {
            if (confirm) {
                respond(recipient, "request-accepted", "<green>Teleport request accepted.</green>");
            }
            respond(requester, "request-accepted-sender", "<green><player> accepted your teleport request.</green>", by);
        }
        P moving = request.here() ? recipient : requester;
        P destination = request.here() ? requester : recipient;
        moveToPlayer(moving, destination);
        return true;
    }

    private boolean moveToPlayer(P moving, P destination) {
        return move(moving, platform.position(destination),
                new Feedback("target-unavailable", "<red>That player is not online or cannot be targeted.</red>"),
                new Feedback("teleported-to-player", "<green>Teleported you to <player>.</green>",
                        Map.of("player", platform.name(destination))));
    }

    private void cancel(P player, String name) {
        P selected = name.isEmpty() ? null : target(player, name);
        if (!name.isEmpty() && selected == null) {
            return;
        }
        List<Request> cancelled = requests.cancel(platform.id(player), selected == null ? null : platform.id(selected));
        if (cancelled.isEmpty()) {
            respond(player, "no-request", "<red>You do not have a pending request.</red>");
            return;
        }
        if (selected == null) {
            respond(player, "request-cancelled-all", "<yellow>All outstanding teleport requests cancelled.</yellow>");
        } else {
            respond(player, "request-cancelled-specific", "<yellow>Outstanding teleport request with <player> cancelled.</yellow>",
                    Map.of("player", platform.name(selected)));
        }
        for (Request request : cancelled) {
            P recipient = platform.find(request.target());
            if (recipient != null) {
                respond(recipient, "request-cancelled-receiver", "<yellow><player> cancelled their teleport request.</yellow>",
                        Map.of("player", platform.name(player)));
            }
        }
    }

    private boolean teleportDisabled(P player) {
        return preferences != null && !preferences.allowsTeleport(platform.id(player));
    }

    private void toggle(P player, String[] args, String command) throws IOException {
        String value = args.length == 0 ? "" : args[0];
        P target = player;
        if (!value.isEmpty() && !value.equalsIgnoreCase("on") && !value.equalsIgnoreCase("off")) {
            if (!platform.allowed(player, "apolune.command." + command + ".others")) {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            target = target(player, value);
            if (target == null) {
                return;
            }
            value = args.length < 2 ? "" : args[1];
        }
        if (!value.isEmpty() && !value.equalsIgnoreCase("on") && !value.equalsIgnoreCase("off")) {
            respond(player, "toggle-usage", "<red>Add on or off, or leave it out to toggle the current setting.</red>");
            return;
        }
        Boolean requested = value.isEmpty() ? null : Boolean.valueOf(value.equalsIgnoreCase("on"));
        boolean next = preferences.update(platform.id(target), command.equals("tpauto"), requested);
        toggled(target, command, next);
        if (!platform.id(target).equals(platform.id(player))) {
            String key = command + (next ? "-enabled" : "-disabled") + "-other";
            respond(player, key, TOGGLES.get(key), Map.of("player", platform.name(target)));
        }
    }

    private void toggled(P player, String name, boolean enabled) {
        String key = name + (enabled ? "-enabled" : "-disabled");
        respond(player, key, TOGGLES.get(key), Map.of("player", platform.name(player)));
    }

    private void location(P player, String command, String[] args, boolean home) throws IOException {
        String name = args.length == 0 ? "" : args[0];
        P owner = player;
        P traveler = player;
        if (home && name.contains(":")) {
            if (!platform.allowed(player, "apolune.command." + command + ".others")) {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            String[] parts = name.split(":", 2);
            owner = target(player, parts[0]);
            if (owner == null) {
                return;
            }
            name = parts[1];
        } else if (command.equals("warp") && args.length == 2) {
            if (!platform.allowed(player, "apolune.command.warp.others")) {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            traveler = target(player, args[1]);
            if (traveler == null) {
                return;
            }
        }
        String namespace = home ? "home/" + platform.id(owner) + "/" : "warp/";
        String kind = home ? "home" : "warp";
        if (command.equals("homes") || command.equals("warps") || (command.equals("warp") && name.isEmpty())
                || (command.equals("home") && name.isEmpty() && locations.get(namespace + "home") == null
                && locations.list(namespace).size() > 1)) {
            List<String> saved = locations.list(namespace);
            String destinations = saved.isEmpty() ? "none" : String.join(", ", saved);
            if (home) {
                respond(player, "home-list", "<gray>Homes: <destinations></gray>",
                        Map.of("player", platform.name(owner), "destinations", destinations));
            } else {
                respond(player, "warp-list", "<gray>Warps: <destinations></gray>", Map.of("destinations", destinations));
            }
            return;
        }
        if (name.isEmpty() && home) {
            List<String> saved = locations.list(namespace);
            if (command.equals("home") && saved.isEmpty()) {
                Position bed = platform.bed(player);
                if (bed == null) {
                    move(player, platform.spawn(player), SPAWN_MISSING, TELEPORTED_SPAWN);
                } else {
                    move(player, bed, BED_MISSING, TELEPORTED_BED);
                }
                return;
            }
            name = command.equals("home") && saved.size() == 1 ? saved.getFirst() : "home";
        }
        if (command.equals("home") && name.equalsIgnoreCase("bed")) {
            move(player, platform.bed(owner), BED_MISSING, TELEPORTED_BED);
            return;
        }
        if (!NAME.matcher(name).matches()) {
            respond(player, kind + "-invalid-name", "<red>Invalid " + kind
                    + " name! Use 1–32 letters, numbers, underscores, or hyphens.</red>");
            return;
        }
        String key = namespace + name.toLowerCase(Locale.ROOT);
        Map<String, String> named = Map.of(kind, name, "player", platform.name(owner));
        Feedback missing = home
                ? new Feedback("home-missing", "<red>Home <home> doesn't exist!</red>", named)
                : new Feedback("warp-missing", "<red>That warp does not exist.</red>", named);
        if (command.startsWith("set")) {
            save(player, key, home
                    ? new Feedback("home-set", "<green>Home <home> set to your current location at <coords> in <world>.</green>", named)
                    : new Feedback("warp-set", "<green>Warp <warp> set at <coords> in <world>.</green>", named));
        } else if (command.startsWith("del")) {
            if (locations.remove(key)) {
                respond(player, kind + "-deleted", "<green>" + (home ? "Home" : "Warp") + " <" + kind + "> has been removed.</green>", named);
            } else {
                respond(player, missing.key(), missing.fallback(), named);
            }
        } else if (command.equals("renamehome")) {
            if (args.length != 2 || !NAME.matcher(args[1]).matches()) {
                respond(player, "renamehome-usage", "<red>Usage: /renamehome [old name] [new name]</red>");
            } else if (locations.rename(key, namespace + args[1].toLowerCase(Locale.ROOT))) {
                respond(player, "home-renamed", "<green>Home <home> has been renamed to <name>.</green>",
                        Map.of("home", name, "name", args[1]));
            } else {
                respond(player, "home-rename-failed",
                        "<red>Home <home> does not exist, or you already have a home named <name>.</red>",
                        Map.of("home", name, "name", args[1]));
            }
        } else if (command.equals("warpinfo")) {
            Position warp = locations.get(key);
            if (warp == null) {
                respond(player, missing.key(), missing.fallback(), named);
            } else {
                respond(player, "warp-info", "<gray>Information for warp <warp>: <x>, <y>, <z> in <world>, yaw <yaw>, pitch <pitch>.</gray>",
                        with(named, coordinates(warp)));
            }
        } else if (!home && !same(traveler, player) && teleportDisabled(traveler)) {
            respond(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
        } else if (home) {
            move(traveler, locations.get(key), missing,
                    new Feedback("teleported-home", "<green>Teleported you to home <home> at <coords> in <world>.</green>", named));
        } else if (move(traveler, locations.get(key), missing,
                new Feedback("teleported-warp", "<green>Teleported you to warp <warp> at <coords> in <world>.</green>", named))
                && !same(traveler, player)) {
            respond(player, "teleported-other-warp", "<green>Teleported <player> to warp <warp>.</green>",
                    Map.of("player", platform.name(traveler), "warp", name));
        }
    }

    private boolean same(P first, P second) {
        return platform.id(first).equals(platform.id(second));
    }

    private static Map<String, String> coordinates(Position position) {
        return Map.of("world", position.world(),
                "x", String.format(Locale.ROOT, "%.2f", position.x()),
                "y", String.format(Locale.ROOT, "%.2f", position.y()),
                "z", String.format(Locale.ROOT, "%.2f", position.z()),
                "yaw", String.format(Locale.ROOT, "%.1f", position.yaw()),
                "pitch", String.format(Locale.ROOT, "%.1f", position.pitch()));
    }

    private void spawn(P player, String[] args) {
        P subject = player;
        if (args.length == 1) {
            if (!platform.allowed(player, "apolune.command.spawn.others")) {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            subject = target(player, args[0]);
            if (subject == null) {
                return;
            }
            if (teleportDisabled(subject)) {
                respond(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
                return;
            }
        } else if (args.length != 0) {
            respond(player, "spawn-usage", "<red>Usage: /spawn [player]</red>");
            return;
        }
        Position configured = locations.get("spawn");
        if (move(subject, configured == null ? platform.spawn(subject) : configured, SPAWN_MISSING, TELEPORTED_SPAWN)
                && !same(subject, player)) {
            respond(player, "teleported-other-spawn", "<green>Teleported <player> to spawn.</green>",
                    Map.of("player", platform.name(subject)));
        }
    }

    /**
     * Saves the player's position under {@code key}. When it replaces an existing destination, the
     * {@code -moved} variant of the feedback key reports the previous location as {@code <old>}.
     */
    private void save(P player, String key, Feedback saved) throws IOException {
        Position previous = locations.get(key);
        Position current = platform.position(player);
        locations.put(key, current);
        if (previous == null) {
            respond(player, saved.key(), saved.fallback(), with(saved.values(), place(current)));
            return;
        }
        String kind = saved.key().substring(0, saved.key().length() - "-set".length());
        String subject = switch (kind) {
            case "home" -> "Home <home>";
            case "warp" -> "Warp <warp>";
            default -> "Spawn location";
        };
        Map<String, String> old = place(previous);
        respond(player, kind + "-moved", "<green>" + subject + " moved from <old> to <coords> in <world>.</green>",
                with(saved.values(), with(place(current), Map.of("old", old.get("coords") + " in " + old.get("world")))));
    }

    /** Teleports the player and reports the destination, or the {@code missing} feedback when there is none. */
    private boolean move(P player, Position position, Feedback missing, Feedback arrived) {
        if (position == null) {
            respond(player, missing.key(), missing.fallback(), missing.values());
            return false;
        }
        if (teleport(player, position) != null) {
            respond(player, arrived.key(), arrived.fallback(), with(arrived.values(), place(position)));
            return true;
        }
        respond(player, "teleport-failed", "<red>Unable to teleport to that destination.</red>");
        return false;
    }

    private void nearby(P player) {
        Position center = platform.position(player);
        List<String> visible = platform.players().stream()
                .filter(other -> !platform.id(other).equals(platform.id(player)) && platform.canSee(player, other))
                .filter(other -> {
                    Position at = platform.position(other);
                    double x = center.x() - at.x();
                    double y = center.y() - at.y();
                    double z = center.z() - at.z();
                    return center.world().equals(at.world()) && x * x + y * y + z * z <= 64 * 64;
                }).map(platform::name).sorted().toList();
        respond(player, "nearby", "<gray>Players nearby: <players></gray>",
                Map.of("players", visible.isEmpty() ? "—" : String.join(", ", visible)));
    }

    private void speed(P player, String command, String[] args) {
        String kind = command;
        int index = 0;
        if (command.equals("speed")) {
            kind = "walkspeed";
            if (args.length > 0 && Set.of("walk", "fly").contains(args[0].toLowerCase(Locale.ROOT))) {
                kind = args[0].equalsIgnoreCase("fly") ? "flyspeed" : "walkspeed";
                index = 1;
            }
        }
        try {
            if (args.length == index + 1) {
                int speed = Integer.parseInt(args[index]);
                if (speed >= 0 && speed <= 10) {
                    String previous = platform.current(player, kind);
                    Map<String, String> values = Map.of("player", platform.name(player),
                            "old", previous == null ? "unknown" : previous, "new", Integer.toString(speed));
                    boolean changed = platform.gameplay(player, kind, speed / 10.0F);
                    if (kind.equals("flyspeed")) {
                        respond(player, changed ? "flyspeed-complete" : "flyspeed-failed", changed
                                ? "<green>Set flying speed from <old> to <new> for <player>.</green>"
                                : "<red>Your flying speed could not be changed.</red>", values);
                    } else {
                        respond(player, changed ? "walkspeed-complete" : "walkspeed-failed", changed
                                ? "<green>Set walking speed from <old> to <new> for <player>.</green>"
                                : "<red>Your walking speed could not be changed.</red>", values);
                    }
                    return;
                }
            }
        } catch (NumberFormatException ignored) {
        }
        if (command.equals("flyspeed")) {
            respond(player, "flight-speed-usage", "<red>Usage: /flyspeed <0–10></red>");
        } else {
            respond(player, "speed-usage", "<red>Usage: /speed [walk|fly] [0–10]</red>");
        }
    }

    private void direct(P player, String command, String[] args) {
        if (command.equals("tp") && args.length >= 3) {
            if (platform.allowed(player, "apolune.command.tppos")) {
                coordinates(player, args);
            } else {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            }
            return;
        }
        PlayerActivity.View known = activity != null && command.equals("tp") && args.length == 1
                ? activity.find(args[0]) : null;
        if (known != null && !known.online() && platform.find(args[0]) == null
                && platform.allowed(player, "apolune.command.tpoffline")) {
            try {
                offline(player, args);
            } catch (IOException failure) {
                respond(player, "storage-error", "<red>Apolune could not save that change. Please try again or contact an administrator.</red>");
            }
            return;
        }
        if (command.equals("tpall")) {
            respond(player, "teleporting-all", "<green>Teleporting all players...</green>");
        }
        DirectTeleports.execute(player, command, args, platform.players(), name -> {
            P found = platform.find(name);
            return found != null && platform.canSee(player, found) ? found : null;
        }, platform::canSee, this::teleportDisabled,
                platform.allowed(player, "apolune.command." + command + ".others"), (moving, destination) -> {
                    if (moveToPlayer(moving, destination) && !same(moving, player) && !command.equals("tpall")) {
                        respond(player, "teleported-other-to-player", "<green>Teleported <player> to <target>.</green>",
                                Map.of("player", platform.name(moving), "target", platform.name(destination)));
                    }
                }, reason -> {
            switch (reason) {
                case USAGE -> respond(player, "direct-teleport-usage",
                        "<red>Name the destination player and, for commands that move someone else, the player to move.</red>");
                case NO_PERMISSION -> respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                case UNAVAILABLE -> respond(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            }
        });
    }

    public boolean coordinates(P player, String[] args) {
        if (args.length >= 3 && args.length <= 6) {
            Position here = platform.position(player);
            try {
                double x = coordinate(args[0], here.x());
                double y = coordinate(args[1], here.y());
                double z = coordinate(args[2], here.z());
                float yaw = args.length >= 5 ? (float) coordinate(args[3], here.yaw()) : here.yaw();
                float pitch = args.length >= 5 ? (float) coordinate(args[4], here.pitch()) : here.pitch();
                if (args.length == 4 || args.length == 6) {
                    Position destination = platform.world(player, args[args.length - 1], false);
                    if (destination == null) {
                        respond(player, "world-missing", "<red>That world does not exist or has no safe place to land.</red>");
                        return false;
                    }
                    here = destination;
                }
                if (Math.abs(x) <= 30_000_000 && Math.abs(y) <= 30_000_000 && Math.abs(z) <= 30_000_000) {
                    return move(player, new Position(here.world(), x, y, z, yaw, Math.clamp(pitch, -90, 90)),
                            new Feedback("world-missing", "<red>That world does not exist or has no safe place to land.</red>"),
                            new Feedback("teleported-coordinates", "<green>Teleported you to <coords> in <world>.</green>"));
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        respond(player, "coordinate-usage", "<red>Usage: /tppos [x y z] [yaw pitch] [world]</red>");
        return false;
    }

    private static double coordinate(String argument, double current) {
        if (!argument.startsWith("~")) {
            return Double.parseDouble(argument);
        }
        return current + (argument.length() == 1 ? 0 : Double.parseDouble(argument.substring(1)));
    }

    private void offline(P player, String[] args) throws IOException {
        PlayerActivity.View view = activity == null || args.length != 1 ? null : activity.find(args[0]);
        Position saved = view != null && !view.online() && platform.find(view.id()) == null ? logout.read(view.id()) : null;
        move(player, saved,
                new Feedback("offline-location-missing", "<red>Unable to find the last known position of <player>.</red>",
                        Map.of("player", args.length == 0 ? "" : args[0])),
                new Feedback("teleported-offline", "<green>Teleported you to <player>'s logout location at <coords> in <world>.</green>",
                        Map.of("player", view == null ? "" : view.name())));
    }

    private void activity(P player, String command, String[] args) {
        if (activity != null) {
            ActivityCommands.execute(activity, platform.id(player), command, args,
                    id -> {
                        P target = platform.find(id);
                        return target != null && platform.canSee(player, target);
                    }, platform.allowed(player, "apolune.command.playtime.others"),
                    (key, fallback, values) -> respond(player, key, fallback, values));
        }
    }

    private void list(P player) {
        var visible = platform.players().stream().filter(target -> platform.canSee(player, target)).map(platform::name)
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
        respond(player, "player-list", "<gray>There are <count> players online: <players></gray>",
                Map.of("count", Integer.toString(visible.size()), "players", String.join(", ", visible)));
    }

    private void positionInfo(P player, String command, String first) {
        P target = player;
        if (!first.isEmpty() && command.equals("getpos")) {
            if (!platform.allowed(player, "apolune.command.getpos.others")) {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            target = target(player, first);
            if (target == null) {
                return;
            }
        }
        Position position = platform.position(target);
        switch (command) {
            case "depth" -> {
                int depth = (int) Math.floor(position.y()) - platform.seaLevel(target);
                Map<String, String> blocks = Map.of("depth", Integer.toString(Math.abs(depth)));
                if (depth > 0) {
                    respond(player, "depth-above", "<gray>You are <depth> block(s) above sea level.</gray>", blocks);
                } else if (depth < 0) {
                    respond(player, "depth-below", "<gray>You are <depth> block(s) below sea level.</gray>", blocks);
                } else {
                    respond(player, "depth", "<gray>You are at sea level.</gray>");
                }
            }
            case "compass" -> {
                List<String> directions = List.of("S", "SW", "W", "NW", "N", "NE", "E", "SE");
                String heading = directions.get(Math.floorMod(Math.round(position.yaw() / 45), directions.size()));
                respond(player, "compass", "<gray>Bearing: <direction> (<degrees> degrees).</gray>",
                        Map.of("direction", heading,
                                "degrees", Integer.toString(Math.floorMod(Math.round(position.yaw()) + 180, 360))));
            }
            default -> showPosition(player, platform.name(target), position);
        }
    }

    private void showPosition(P player, String name, Position position) {
        respond(player, "position", "<gray><player> · <world> · <x>, <y>, <z> · yaw <yaw>, pitch <pitch></gray>",
                with(coordinates(position), Map.of("player", name)));
    }

    private void itemInfo(P player, String argument) {
        String item = platform.itemId(player, argument);
        if (item == null) {
            respond(player, "item-unknown", "<red>That item does not exist. Check the item ID and try again.</red>");
        } else {
            respond(player, "item-id", "<gray>Item ID: <item></gray>", Map.of("item", item));
        }
    }

    private void give(P player, String[] args) {
        P recipient = args.length >= 2 ? target(player, args[0]) : null;
        if (recipient == null) {
            if (args.length < 2) {
                respond(player, "give-usage", "<red>Usage: /give [player] [item] [amount]</red>");
            }
            return;
        }
        String[] item = Arrays.copyOfRange(args, 1, args.length);
        Map<String, String> values = Map.of("player", platform.name(recipient), "sender", platform.name(player),
                "item", itemName(recipient, item[0]), "amount", Integer.toString(UtilityArguments.itemCount(item)));
        if (!platform.operation(recipient, "item", item)) {
            respond(player, "give-failed",
                    "<red>That item does not exist or is disabled, or the amount is not between 1 and 2304.</red>", values);
            return;
        }
        respond(player, "give-complete", "<green>Giving <amount> of <item> to <player>.</green>", values);
        if (!same(player, recipient)) {
            respond(recipient, "give-received", "<green><sender> gave you <amount> × <item>.</green>", values);
        }
    }

    private String itemName(P player, String input) {
        String id = platform.itemId(player, input);
        return id == null ? input : id;
    }

    private void operation(P player, String command, String[] args) {
        if (command.equals("serverinfo")) {
            respond(player, "server-memory", "<gray>Java heap in use: <used> MiB, max: <max> MiB.</gray>",
                    Map.of("used", Long.toString((Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20),
                            "max", Long.toString(Runtime.getRuntime().maxMemory() >> 20)));
            return;
        }
        if (command.equals("time") && args.length == 0) {
            respond(player, "world-time", "<gray>The current time in <world> is <ticks> ticks.</gray>",
                    Map.of("world", platform.position(player).world(),
                            "ticks", Long.toString(Math.floorMod(platform.time(player), 24000))));
            return;
        }
        Map<String, String> values = new HashMap<>();
        values.put("player", platform.name(player));
        values.put("world", platform.position(player).world());
        values.put("item", itemName(player, ""));
        String key = command + "-complete";
        String success;
        String failure;
        switch (command) {
            case "item" -> {
                values.put("item", args.length == 0 ? "" : itemName(player, args[0]));
                values.put("amount", Integer.toString(UtilityArguments.itemCount(args)));
                success = "<green>Giving <amount> of <item>.</green>";
                failure = "<red>That item does not exist or is disabled, or the amount is not between 1 and 2304.</red>";
            }
            case "more" -> {
                success = "<green>Filled your stack of <item> to its maximum size.</green>";
                failure = "<red>Hold an item in your main hand to fill its stack.</red>";
            }
            case "hat" -> {
                success = "<green>Enjoy your new hat!</green>";
                failure = "<red>You must have something to wear in your hand.</red>";
            }
            case "rest" -> {
                success = "<green>You feel well rested.</green>";
                failure = "<red>Your time since last rest could not be reset.</red>";
            }
            case "gamemode" -> {
                values.put("old", current(player, "gamemode"));
                values.put("new", UtilityArguments.mode(args));
                success = "<green>Set game mode from <old> to <new> for <player>.</green>";
                failure = "<red>You need to specify a valid player/mode.</red>";
            }
            case "time", "day", "night" -> {
                values.put("old", Long.toString(Math.floorMod(platform.time(player), 24000)));
                values.put("new", Long.toString(Math.floorMod(UtilityArguments.time(command, args), 24000)));
                success = switch (command) {
                    case "day" -> "<green>The time was set to day (<new> ticks) in <world>.</green>";
                    case "night" -> "<green>The time was set to night (<new> ticks) in <world>.</green>";
                    default -> "<green>The time was set to <new> ticks in <world>.</green>";
                };
                failure = command.equals("time")
                        ? "<red>Use /time set with day, noon, night, midnight, or a tick count. "
                        + "Worlds without a day-night cycle cannot change time.</red>"
                        : "<red>This world does not have a day-night cycle.</red>";
            }
            case "weather" -> {
                var weather = UtilityArguments.Weather.parse(args);
                values.put("old", current(player, "weather"));
                values.put("new", weather == null ? "" : weather.thunder() ? "thunder" : weather.rain() ? "rain" : "clear");
                values.put("duration", weather == null ? "" : Integer.toString(weather.ticks() / 20));
                success = "<green>You set the weather from <old> to <new> in <world> for <duration> seconds.</green>";
                failure = "<red>Use /weather with clear, rain, or thunder, optionally followed by a duration "
                        + "from 1 to 1000000 seconds.</red>";
            }
            case "itemname" -> {
                String previous = platform.current(player, "itemname");
                values.put("old", previous == null ? "its default name" : previous);
                values.put("new", String.join(" ", args));
                if (args.length == 0) {
                    key = "itemname-cleared";
                    success = "<green>You have cleared this item's name (was \"<old>\").</green>";
                } else {
                    success = "<green>You have renamed your held item from \"<old>\" to \"<new>\".</green>";
                }
                failure = "<red>You need to hold an item to rename it.</red>";
            }
            case "itemlore" -> {
                String action = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
                failure = "<red>Hold an item and use /itemlore add, /itemlore set with a line number, or /itemlore clear. "
                        + "Items can have up to 32 lore lines.</red>";
                switch (action) {
                    case "add" -> {
                        key = "itemlore-added";
                        values.put("new", String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
                        success = "<green>You have added \"<new>\" to your held item's lore.</green>";
                    }
                    case "set" -> {
                        key = "itemlore-set";
                        values.put("line", args.length < 2 ? "" : args[1]);
                        String previous = args.length < 2 ? null : platform.current(player, "itemlore:" + args[1]);
                        values.put("old", previous == null ? "" : previous);
                        values.put("new", args.length < 3 ? "" : String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                        success = "<green>You have set line <line> of your held item's lore from \"<old>\" to \"<new>\".</green>";
                    }
                    default -> {
                        key = "itemlore-cleared";
                        success = "<green>You have cleared this item's lore.</green>";
                    }
                }
            }
            case "enchant" -> {
                String enchantment = args.length == 0 ? "" : args[0];
                String previous = args.length == 0 ? null : platform.current(player, "enchant:" + enchantment);
                values.put("enchantment", enchantment);
                values.put("old", previous == null ? "0" : previous);
                values.put("new", args.length < 2 ? "1" : args[1]);
                if ("0".equals(values.get("new"))) {
                    key = "enchant-removed";
                    success = "<green>The enchantment <enchantment> has been removed from your item in hand.</green>";
                } else {
                    success = "<green>The enchantment <enchantment> on your item in hand has been changed from level <old> to <new>.</green>";
                }
                failure = "<red>That enchantment cannot be applied. Hold a compatible item and use a valid enchantment "
                        + "ID and level.</red>";
            }
            case "clearinventory" -> {
                success = "<green>Cleared all inventory items from <player>.</green>";
                failure = "<red>/clearinventory only clears your own inventory and takes no arguments.</red>";
            }
            default -> throw new IllegalArgumentException("Unknown operation " + command);
        }
        if (platform.operation(player, command, args)) {
            respond(player, key, success, values);
        } else {
            respond(player, command + "-failed", failure, values);
        }
    }

    private String current(P player, String setting) {
        String value = platform.current(player, setting);
        return value == null ? "unknown" : value;
    }

    private void experience(P player, String[] args) {
        String action = args.length == 0 ? "show" : args[0].toLowerCase(Locale.ROOT);
        boolean amountRequired = Set.of("give", "set").contains(action);
        if (!Set.of("show", "reset", "set", "give").contains(action)
                || args.length > (amountRequired ? 3 : 2) || (amountRequired && args.length < 2)) {
            respond(player, "exp-usage", "<red>Usage: /exp [show|reset|set|give] [player] [levels]</red>");
            return;
        }
        boolean hasTarget = args.length == (amountRequired ? 3 : 2);
        P subject = player;
        if (hasTarget) {
            if (!platform.allowed(player, "apolune.command.exp.others")) {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            subject = target(player, args[1]);
            if (subject == null) {
                return;
            }
        }
        String level = Integer.toString(platform.experienceLevel(subject));
        if (action.equals("show")) {
            respond(player, "experience", "<gray><player> is at level <level>.</gray>",
                    Map.of("player", platform.name(subject), "level", level));
            return;
        }
        if (!platform.allowed(player, "apolune.command.exp.change")) {
            respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        String amount = amountRequired ? args[args.length - 1] : "0";
        if (!platform.operation(subject, "exp", new String[]{action, amount})) {
            respond(player, "exp-failed", "<red>Experience levels must be a whole number from 0 to 10000.</red>");
            return;
        }
        Map<String, String> values = Map.of("player", platform.name(subject), "amount", amount, "old", level,
                "new", Integer.toString(platform.experienceLevel(subject)));
        switch (action) {
            case "give" -> respond(player, "exp-given",
                    "<green><player> now has level <new> (was <old>) after receiving <amount> levels.</green>", values);
            case "set" -> respond(player, "exp-set",
                    "<green><player> now has level <new> (was <old>).</green>", values);
            default -> respond(player, "exp-reset",
                    "<green><player> now has level 0 (was <old>).</green>", values);
        }
    }

    private void gameplay(P player, String command, float value) {
        String item = command.equals("repair") ? itemName(player, "") : "";
        if (!platform.gameplay(player, command, value)) {
            respond(player, command + "-failed", switch (command) {
                case "fly" -> "<red>Your flight could not be toggled.</red>";
                case "heal" -> "<red>You could not be healed.</red>";
                case "feed" -> "<red>Your hunger could not be restored.</red>";
                case "repair" -> "<red>This item cannot be repaired, or it does not need repairing.</red>";
                case "extinguish" -> "<red>The fire on you could not be put out.</red>";
                default -> "<red>Your invulnerability could not be toggled.</red>";
            });
            return;
        }
        switch (command) {
            case "fly", "invuln" -> toggled(player, command, platform.ability(player, command));
            case "heal" -> respond(player, "heal-complete", "<green>You have been healed.</green>");
            case "feed" -> respond(player, "feed-complete", "<green>Your appetite was sated.</green>");
            case "repair" -> respond(player, "repair-complete", "<green>You have successfully repaired your: <item>.</green>", Map.of("item", item));
            default -> respond(player, "extinguish-complete", "<green>You extinguished yourself.</green>");
        }
    }

    private void openMenu(P player, String command) {
        if (!platform.gameplay(player, command, 0)) {
            respond(player, command + "-failed", "<red>The " + switch (command) {
                case "enderchest" -> "ender chest";
                case "cartographytable" -> "cartography table";
                case "smithingtable" -> "smithing table";
                case "workbench" -> "crafting table";
                default -> command;
            } + " could not be opened.</red>");
        }
    }

    private void sudo(P sender, String[] args) {
        if (args.length < 2) {
            respond(sender, "sudo-usage", "<red>Usage: /sudo <player> <command></red>");
            return;
        }
        P target = target(sender, args[0]);
        if (target == null) {
            return;
        }
        if (platform.allowed(target, "apolune.sudo.exempt")) {
            respond(sender, "sudo-exempt", "<red>You cannot sudo <player>.</red>", Map.of("player", platform.name(target)));
            return;
        }
        String command = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
        Matcher word = FIRST_WORD.matcher(command);
        if (!word.find() || word.group(1).equalsIgnoreCase("sudo")
                || word.group(1).toLowerCase(Locale.ROOT).endsWith(":sudo")
                || command.toLowerCase(Locale.ROOT).startsWith("c:")) {
            respond(sender, "sudo-invalid", "<red>Enter a command that the player's current server can run.</red>");
            return;
        }
        String dispatched = command.startsWith("/") ? command.substring(1) : command;
        if (platform.command(target, dispatched)) {
            respond(sender, "sudo-dispatched", "<green>Forcing <player> to run: /<command></green>",
                    Map.of("player", platform.name(target), "command", dispatched));
        } else {
            respond(sender, "sudo-failed", "<red><player>'s server could not run that command.</red>",
                    Map.of("player", platform.name(target)));
        }
    }

    private P target(P player, String name) {
        P result = platform.find(name);
        if (result == null || !platform.canSee(player, result)) {
            respond(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            return null;
        }
        return result;
    }

    public static String canonical(String command) {
        return switch (command) {
            case "tpcancel" -> "tpacancel";
            case "tpyes" -> "tpaccept";
            case "tpno" -> "tpdeny";
            case "god" -> "invuln";
            case "j" -> "jump";
            case "teleport", "tele", "tp2p" -> "tp";
            case "call", "tpask" -> "tpa";
            case "ci" -> "clearinventory";
            case "ext" -> "extinguish";
            case "ec" -> "enderchest";
            case "wb" -> "workbench";
            case "disposal" -> "wastebin";
            default -> command;
        };
    }

    public boolean allowed(P player, String command) {
        return platform.allowed(player, "apolune.command." + canonical(command));
    }

    private void respond(P player, String key, String fallback) {
        respond(player, key, fallback, Map.of());
    }

    private void respond(P player, String key, String fallback, Map<String, String> values) {
        BackendSettings settings = this.settings.get();
        platform.message(player, settings.prefix(), settings.messages().getOrDefault(key, fallback), values);
    }
}
