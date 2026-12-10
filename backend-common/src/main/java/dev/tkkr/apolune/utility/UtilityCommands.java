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
        boolean command(P player, String command);
        void inventory(P viewer, P target);
        String eligibleUnlimitedItem(P player, String name);
        boolean vanish(P player);
        boolean canSee(P viewer, P target);
        void message(P player, String prefix, String template, Map<String, String> values);
    }

    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9_-]{1,32}");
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
            respond(player, "disabled", "<red>Apolune utilities are unavailable.</red>");
            return;
        }
        if (!allowed(player, command)) {
            respond(player, "no-permission", "<red>You do not have permission.</red>");
            return;
        }
        String first = args.length == 0 ? "" : args[0];
        try {
            switch (command) {
                case "tpa", "tpahere" -> request(player, first, command.equals("tpahere"));
                case "tpaccept", "tpdeny" -> answer(player, first, command.equals("tpaccept"));
                case "tpaall" -> {
                    if (!first.isEmpty() && !platform.allowed(player, "apolune.command.tpaall.others")) {
                        respond(player, "no-permission", "<red>You do not have permission.</red>");
                        return;
                    }
                    P destination = first.isEmpty() ? player : target(player, first);
                    if (destination != null) {
                        platform.players().stream().filter(other -> !platform.id(other).equals(platform.id(destination))
                                && platform.canSee(player, other) && platform.canSee(other, destination)
                                && !teleportDisabled(other))
                                .forEach(other -> request(destination, platform.name(other), true));
                    }
                }
                case "tpacancel" -> cancel(player, first);
                case "tpauto", "tptoggle" -> toggle(player, args, command);
                case "tp", "tpo", "tphere", "tpohere", "tpall" -> direct(player, command, args);
                case "tppos" -> coordinates(player, args);
                case "tpoffline" -> offline(player, args);
                case "home", "sethome", "delhome", "homes", "renamehome" -> location(player, command, args, true);
                case "warp", "setwarp", "delwarp", "warps", "warpinfo" -> location(player, command, args, false);
                case "setspawn" -> save(player, "spawn");
                case "spawn" -> spawn(player, args);
                case "back" -> move(player, previous(player) == null ? null : previous(player).position());
                case "world" -> move(player, platform.world(player, first, true));
                case "bed" -> move(player, platform.bed(player));
                case "top" -> move(player, platform.top(player));
                case "bottom" -> move(player, platform.bottom(player));
                case "jump" -> move(player, platform.jump(player));
                case "playtime", "seen", "whois" -> activity(player, command, args);
                case "list" -> list(player);
                case "ping" -> respond(player, "ping", "<gray>Your latency is <ping> ms.</gray>",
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
                case "fly", "heal", "feed", "repair", "extinguish", "invuln", "enderchest",
                        "workbench", "anvil", "grindstone", "stonecutter", "cartographytable", "smithingtable", "loom", "wastebin" -> gameplay(player, command, 0);
                case "sudo" -> sudo(player, args);
                case "invsee" -> {
                    P target = target(player, first);
                    if (target != null) {
                        platform.inventory(player, target);
                    }
                }
                case "vanish" -> state(player, platform.vanish(player));
                case "unlimited" -> unlimited(player, first);
                default -> throw new IllegalArgumentException("Unknown utility " + command);
            }
        } catch (IOException failure) {
            respond(player, "storage-error", "<red>Apolune could not save that change.</red>");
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
            state(player, false);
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
        state(player, next);
    }

    private void request(P player, String name, boolean here) {
        P recipient = target(player, name);
        if (recipient == null) {
            return;
        }
        UUID senderId = platform.id(player);
        UUID targetId = platform.id(recipient);
        if (senderId.equals(targetId) || teleportDisabled(recipient)) {
            respond(player, "target-unavailable", "<red>That player is unavailable.</red>");
            return;
        }
        Request request = requests.create(senderId, targetId, here, settings.get().teleportRequestTimeoutSeconds());
        if (preferences.autoAccept(targetId)) {
            finish(recipient, request, true);
            return;
        }
        respond(player, "request-sent", "<green>Teleport request sent to <player>.</green>",
                Map.of("player", platform.name(recipient)));
        respond(recipient, here ? "request-received-here" : "request-received",
                here
                        ? "<yellow><player> asks you to teleport to them. Use /tpaccept or /tpdeny.</yellow>"
                        : "<yellow><player> asks to teleport to you. Use /tpaccept or /tpdeny.</yellow>",
                Map.of("player", platform.name(player)));
    }

    private void answer(P player, String sender, boolean accept) {
        List<Request> incoming = requests.incoming(platform.id(player)).stream()
                .filter(request -> {
                    P found = platform.find(request.sender());
                    return found != null && (sender.isEmpty() || sender.equals("*")
                            || platform.name(found).equalsIgnoreCase(sender));
                }).toList();
        if (incoming.isEmpty()) {
            respond(player, "no-request", "<red>You have no matching teleport request.</red>");
            return;
        }
        for (Request request : sender.equals("*") ? incoming : incoming.subList(0, 1)) {
            finish(player, request, accept);
        }
    }

    private void finish(P recipient, Request request, boolean accept) {
        if (!requests.take(request)) {
            return;
        }
        P requester = platform.find(request.sender());
        if (requester == null || !platform.canSee(requester, recipient)) {
            respond(recipient, "target-unavailable", "<red>That player is unavailable.</red>");
            return;
        }
        if (!accept || teleportDisabled(recipient)) {
            respond(requester, "request-denied", "<yellow>Your teleport request was denied.</yellow>");
            respond(recipient, "request-denied-receiver", "<yellow>Teleport request denied.</yellow>");
            return;
        }
        P moving = request.here() ? recipient : requester;
        P destination = request.here() ? requester : recipient;
        move(moving, platform.position(destination));
    }

    private void cancel(P player, String name) {
        P selected = name.isEmpty() ? null : target(player, name);
        if (!name.isEmpty() && selected == null) {
            return;
        }
        List<Request> cancelled = requests.cancel(platform.id(player), selected == null ? null : platform.id(selected));
        if (cancelled.isEmpty()) {
            respond(player, "no-request", "<red>You have no matching teleport request.</red>");
            return;
        }
        respond(player, "request-cancelled", "<yellow>Teleport request cancelled.</yellow>");
        for (Request request : cancelled) {
            P recipient = platform.find(request.target());
            if (recipient != null) {
                respond(recipient, "request-cancelled", "<yellow>Teleport request cancelled.</yellow>");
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
                respond(player, "no-permission", "<red>You do not have permission.</red>");
                return;
            }
            target = target(player, value);
            if (target == null) {
                return;
            }
            value = args.length < 2 ? "" : args[1];
        }
        if (!value.isEmpty() && !value.equalsIgnoreCase("on") && !value.equalsIgnoreCase("off")) {
            respond(player, "toggle-usage", "<red>Use on or off.</red>");
            return;
        }
        Boolean requested = value.isEmpty() ? null : Boolean.valueOf(value.equalsIgnoreCase("on"));
        boolean next = preferences.update(platform.id(target), command.equals("tpauto"), requested);
        state(target, next);
        if (!target.equals(player)) {
            state(player, next);
        }
    }

    private void state(P player, boolean active) {
        respond(player, active ? "enabled" : "off", active ? "<green>Enabled.</green>" : "<yellow>Disabled.</yellow>");
    }

    private void location(P player, String command, String[] args, boolean home) throws IOException {
        String name = args.length == 0 ? "" : args[0];
        P owner = player;
        P traveler = player;
        if (home && name.contains(":")) {
            if (!platform.allowed(player, "apolune.command." + command + ".others")) {
                respond(player, "no-permission", "<red>You do not have permission.</red>");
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
                respond(player, "no-permission", "<red>You do not have permission.</red>");
                return;
            }
            traveler = target(player, args[1]);
            if (traveler == null) {
                return;
            }
        }
        String namespace = home ? "home/" + platform.id(owner) + "/" : "warp/";
        if (command.equals("homes") || command.equals("warps") || (command.equals("warp") && name.isEmpty())
                || (command.equals("home") && name.isEmpty() && locations.get(namespace + "home") == null
                && locations.list(namespace).size() > 1)) {
            respond(player, "location-list", "<gray>Saved destinations: <destinations></gray>",
                    Map.of("destinations", String.join(", ", locations.list(namespace))));
            return;
        }
        if (name.isEmpty() && home) {
            List<String> saved = locations.list(namespace);
            if (command.equals("home") && saved.isEmpty()) {
                Position bed = platform.bed(player);
                move(player, bed == null ? platform.spawn(player) : bed);
                return;
            }
            name = command.equals("home") && saved.size() == 1 ? saved.getFirst() : "home";
        }
        if (command.equals("home") && name.equalsIgnoreCase("bed")) {
            move(player, platform.bed(owner));
            return;
        }
        if (!NAME.matcher(name).matches()) {
            respond(player, "invalid-location", "<red>Enter a valid destination name.</red>");
            return;
        }
        String key = namespace + name.toLowerCase(Locale.ROOT);
        if (command.startsWith("set")) {
            save(player, key);
        } else if (command.startsWith("del")) {
            if (locations.remove(key)) {
                respond(player, "location-removed", "<green>Destination removed.</green>");
            } else {
                respond(player, "location-missing", "<red>That destination was not found.</red>");
            }
        } else if (command.equals("renamehome")) {
            if (args.length != 2 || !NAME.matcher(args[1]).matches()) {
                respond(player, "renamehome-usage", "<red>Usage: /renamehome [old name] [new name]</red>");
            } else if (locations.rename(key, namespace + args[1].toLowerCase(Locale.ROOT))) {
                respond(player, "location-saved", "<green>Destination saved.</green>");
            } else {
                respond(player, "location-rename-failed", "<red>The original destination is missing or the new name is already in use.</red>");
            }
        } else if (command.equals("warpinfo")) {
            showPosition(player, name, locations.get(key));
        } else if (!home && traveler != player && teleportDisabled(traveler)) {
            respond(player, "target-unavailable", "<red>That player is unavailable.</red>");
        } else {
            move(traveler, locations.get(key));
        }
    }

    private void spawn(P player, String[] args) {
        P subject = player;
        if (args.length == 1) {
            if (!platform.allowed(player, "apolune.command.spawn.others")) {
                respond(player, "no-permission", "<red>You do not have permission.</red>");
                return;
            }
            subject = target(player, args[0]);
            if (subject == null) {
                return;
            }
            if (teleportDisabled(subject)) {
                respond(player, "target-unavailable", "<red>That player is unavailable.</red>");
                return;
            }
        } else if (args.length != 0) {
            respond(player, "spawn-usage", "<red>Usage: /spawn [player]</red>");
            return;
        }
        Position configured = locations.get("spawn");
        move(subject, configured == null ? platform.spawn(subject) : configured);
    }

    private void save(P player, String key) throws IOException {
        locations.put(key, platform.position(player));
        respond(player, "location-saved", "<green>Destination saved.</green>");
    }

    private boolean move(P player, Position position) {
        if (position == null) {
            respond(player, "location-missing", "<red>That destination was not found.</red>");
            return false;
        }
        if (teleport(player, position) != null) {
            respond(player, "teleported", "<green>Teleported.</green>");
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
        respond(player, "nearby", "<gray>Nearby players: <players></gray>",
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
                    gameplay(player, kind, speed / 10.0F);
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
                respond(player, "no-permission", "<red>You do not have permission.</red>");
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
                respond(player, "storage-error", "<red>Apolune could not save that change.</red>");
            }
            return;
        }
        DirectTeleports.execute(player, command, args, platform.players(), name -> {
            P found = platform.find(name);
            return found != null && platform.canSee(player, found) ? found : null;
        }, platform::canSee, this::teleportDisabled,
                platform.allowed(player, "apolune.command." + command + ".others"), (moving, destination) ->
                        move(moving, platform.position(destination)), reason -> {
            switch (reason) {
                case USAGE -> respond(player, "direct-teleport-usage",
                        "<red>Supply a destination player and, where applicable, a player to move.</red>");
                case NO_PERMISSION -> respond(player, "no-permission", "<red>You do not have permission.</red>");
                case UNAVAILABLE -> respond(player, "target-unavailable", "<red>That player is unavailable.</red>");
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
                        respond(player, "location-missing", "<red>That destination was not found.</red>");
                        return false;
                    }
                    here = destination;
                }
                if (Math.abs(x) <= 30_000_000 && Math.abs(y) <= 30_000_000 && Math.abs(z) <= 30_000_000) {
                    return move(player, new Position(here.world(), x, y, z, yaw, Math.clamp(pitch, -90, 90)));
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
        if (view != null && !view.online() && teleportOffline(player, view.id()) != null) {
            respond(player, "teleported", "<green>Teleported.</green>");
        } else {
            respond(player, "offline-location-missing", "<red>No logout location was found for that offline player.</red>");
        }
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
        respond(player, "player-list", "<gray>Players online (<count>): <players></gray>",
                Map.of("count", Integer.toString(visible.size()), "players", String.join(", ", visible)));
    }

    private void positionInfo(P player, String command, String first) {
        P target = player;
        if (!first.isEmpty() && command.equals("getpos")) {
            if (!platform.allowed(player, "apolune.command.getpos.others")) {
                respond(player, "no-permission", "<red>You do not have permission.</red>");
                return;
            }
            target = target(player, first);
            if (target == null) {
                return;
            }
        }
        Position position = platform.position(target);
        switch (command) {
            case "depth" -> respond(player, "depth", "<gray>Depth relative to sea level: <depth> blocks.</gray>",
                    Map.of("depth", Integer.toString((int) Math.floor(position.y()) - platform.seaLevel(target))));
            case "compass" -> {
                List<String> directions = List.of("S", "SW", "W", "NW", "N", "NE", "E", "SE");
                String heading = directions.get(Math.floorMod(Math.round(position.yaw() / 45), directions.size()));
                respond(player, "compass", "<gray>Heading <direction>.</gray>", Map.of("direction", heading));
            }
            default -> showPosition(player, platform.name(target), position);
        }
    }

    private void showPosition(P player, String name, Position position) {
        if (position == null) {
            respond(player, "location-missing", "<red>That destination was not found.</red>");
            return;
        }
        respond(player, "position", "<gray><player> · <world> · <x>, <y>, <z> · yaw <yaw>, pitch <pitch></gray>",
                Map.of("player", name, "world", position.world(),
                        "x", String.format(Locale.ROOT, "%.2f", position.x()),
                        "y", String.format(Locale.ROOT, "%.2f", position.y()),
                        "z", String.format(Locale.ROOT, "%.2f", position.z()),
                        "yaw", String.format(Locale.ROOT, "%.1f", position.yaw()),
                        "pitch", String.format(Locale.ROOT, "%.1f", position.pitch())));
    }

    private void itemInfo(P player, String argument) {
        String item = platform.itemId(player, argument);
        if (item == null) {
            respond(player, "item-unknown", "<red>Unknown item.</red>");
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
        operationResult(player, platform.operation(recipient, "item", Arrays.copyOfRange(args, 1, args.length)));
    }

    private void operation(P player, String command, String[] args) {
        if (command.equals("serverinfo")) {
            respond(player, "server-memory", "<gray>Java heap in use: <used> MiB, max: <max> MiB.</gray>",
                    Map.of("used", Long.toString((Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20),
                            "max", Long.toString(Runtime.getRuntime().maxMemory() >> 20)));
        } else if (command.equals("time") && args.length == 0) {
            respond(player, "world-time", "<gray>World time: <ticks> ticks.</gray>",
                    Map.of("ticks", Long.toString(Math.floorMod(platform.time(player), 24000))));
        } else {
            operationResult(player, platform.operation(player, command, args));
        }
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
                respond(player, "no-permission", "<red>You do not have permission.</red>");
                return;
            }
            subject = target(player, args[1]);
            if (subject == null) {
                return;
            }
        }
        if (!action.equals("show")) {
            if (!platform.allowed(player, "apolune.command.exp.change")) {
                respond(player, "no-permission", "<red>You do not have permission.</red>");
                return;
            }
            String amount = amountRequired ? args[args.length - 1] : "0";
            if (!platform.operation(subject, "exp", new String[]{action, amount})) {
                operationResult(player, false);
                return;
            }
        }
        respond(player, "experience", "<gray><player> is at experience level <level>.</gray>",
                Map.of("player", platform.name(subject), "level", Integer.toString(platform.experienceLevel(subject))));
    }

    private void operationResult(P player, boolean success) {
        respond(player, success ? "utility-complete" : "utility-failed",
                success ? "<green>Done.</green>" : "<red>Apolune could not complete that action.</red>");
    }

    private void gameplay(P player, String command, float value) {
        if (!platform.gameplay(player, command, value)) {
            respond(player, "utility-failed", "<red>Apolune could not complete that action.</red>");
        } else if (Set.of("fly", "heal", "feed", "repair", "extinguish", "invuln", "flyspeed", "walkspeed").contains(command)) {
            respond(player, command + "-complete", "<green>Updated.</green>");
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
            respond(sender, "sudo-exempt", "<red>You cannot run a command as that player.</red>");
            return;
        }
        String command = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
        Matcher word = FIRST_WORD.matcher(command);
        if (!word.find() || word.group(1).equalsIgnoreCase("sudo")
                || word.group(1).toLowerCase(Locale.ROOT).endsWith(":sudo")
                || command.toLowerCase(Locale.ROOT).startsWith("c:")) {
            respond(sender, "sudo-invalid", "<red>Enter a backend command.</red>");
            return;
        }
        if (platform.command(target, command.startsWith("/") ? command.substring(1) : command)) {
            respond(sender, "sudo-dispatched", "<green>Dispatched the command as <player>.</green>",
                    Map.of("player", platform.name(target)));
        } else {
            respond(sender, "sudo-invalid", "<red>Enter a backend command.</red>");
        }
    }

    private P target(P player, String name) {
        P result = platform.find(name);
        if (result == null || !platform.canSee(player, result)) {
            respond(player, "target-unavailable", "<red>That player is unavailable.</red>");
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
