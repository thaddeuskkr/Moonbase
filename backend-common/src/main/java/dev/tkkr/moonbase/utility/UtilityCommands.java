package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.link.BackendSettings;
import dev.tkkr.moonbase.link.BackendActions.Type;

import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import dev.tkkr.moonbase.utility.TeleportRequests.Request;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UtilityCommands<P> {
    /** Lets a player see vanished players. */
    public static final String VANISH_SEE = "moonbase.vanish.see";
    /** Makes a player join vanished, without a join message. */
    public static final String VANISH_JOIN = "moonbase.vanish.join";
    /** The standalone fallback for {@code vanish-usage}, shared with the proxy. */
    public static final String VANISH_USAGE = "<red>Usage: " + ClickArguments.suggest("/vanish ", "/vanish [on|off]")
            + "</red>";
    /** The standalone fallbacks for {@code ping} and {@code ping-other}, shared with the proxy. */
    public static final String PING = "<gray>Pong! Your latency is <ping> ms.</gray>";
    public static final String PING_OTHER = "<gray><player>'s latency is <ping> ms.</gray>";
    public static final Set<String> PROXY_COMMANDS = Set.of(
            "tpa", "tpahere", "tpaall", "tpaccept", "tpyes", "tpdeny", "tpno", "tpacancel", "tpcancel",
            "tpauto", "tptoggle", "tp", "teleport", "tele", "tp2p", "call", "tpask", "tpo", "tphere", "s", "tpohere",
            "tpall", "tpoffline", "otp", "offlinetp", "tpoff", "back", "return", "sudo", "vanish", "v");
    /**
     * Vanilla command names Moonbase can take over for players. {@code tp} also covers vanilla's {@code teleport}.
     * The vanilla command stays available as {@code /minecraft:<name>}.
     */
    public static final List<String> VANILLA_OVERRIDES = List.of(
            "gamemode", "give", "time", "weather", "clear", "xp", "enchant", "tp", "list", "help");
    public static final Set<String> NETWORK_ACTIVITY_COMMANDS = Set.of(
            "playtime", "playtimetop", "ptop", "seen", "list", "online", "playerlist", "plist", "who", "ping", "pong",
            "whois");
    public static final List<String> COMMANDS = List.of(
            "tpa", "tpahere", "tpaall", "tpaccept", "tpyes", "tpdeny", "tpno", "tpacancel", "tpcancel", "tpauto",
            "tptoggle", "tp", "teleport", "tele", "tp2p", "call", "tpask", "tpo", "tphere", "s", "tpohere", "tpall",
            "tpoffline", "otp", "offlinetp", "tpoff", "tppos", "jump", "j", "jumpto", "bottom",
            "home", "sethome", "createhome", "delhome", "remhome", "rmhome", "renamehome", "homes",
            "warp", "setwarp", "createwarp", "delwarp", "remwarp", "rmwarp", "warps", "warpinfo",
            "spawn", "setspawn", "back", "return", "world", "sudo", "invsee", "vanish", "v", "unlimited", "ul", "unl",
            "fly", "flyspeed", "fspeed", "walkspeed", "wspeed", "speed", "heal", "feed", "eat", "repair", "fix",
            "extinguish", "ext", "lightning", "smite", "shock", "strike", "thor", "invuln", "god", "godmode", "tgm",
            "enderchest", "ec", "echest", "workbench", "wb", "craft", "wbench", "anvil", "grindstone", "stonecutter",
            "cartographytable", "carttable", "smithingtable", "smithtable", "loom", "wastebin", "disposal", "trash", "bin",
            "top", "near", "nearby", "bed", "rules", "motd", "help", "suicide",
            "playtime", "playtimetop", "ptop", "seen", "list", "online", "playerlist", "plist", "who", "ping", "pong",
            "whois",
            "depth", "height", "compass", "direction",
            "getpos", "coords", "position", "whereami", "getlocation", "getloc", "rest", "hat", "head",
            "more", "item", "i", "give", "itemdb", "itemname", "iname", "itemrename", "irename",
            "itemlore", "lore", "ilore", "enchant", "enchantment", "exp", "xp",
            "clearinventory", "ci", "clean", "clear", "clearinvent",
            "gamemode", "gm", "gmc", "creative", "creativemode", "gms", "survival", "survivalmode",
            "gma", "adventure", "adventuremode", "gmsp", "sp", "spec", "spectator", "gmt",
            "time", "day", "night", "weather", "sun", "rain", "storm", "serverinfo", "mem", "memory");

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
        /**
         * Applies a player effect: toggles {@code fly} and {@code invuln}, sets {@code flyspeed} and {@code walkspeed},
         * and runs {@code heal}, {@code feed}, {@code repair}, {@code extinguish}, the menus, {@code hover}, which
         * starts a player who may fly flying, and {@code suicide}, which kills the player as {@code /kill} does.
         * {@code lightning} strikes the player with lightning, and {@code lightning-sight} strikes the block the player
         * is looking at, returning false when no block is in range.
         * Returns false when the effect did not apply.
         */
        boolean gameplay(P player, String command, float value);
        /**
         * Reports whether a standing player fits at {@code destination} without suffocating or touching fire, lava, or
         * another harmful block. With {@code supported}, the player must also stand on something, or have ground or
         * water within three blocks below them. A destination in a world that is not loaded counts as safe, so the
         * teleport itself reports the failure.
         */
        boolean safe(P player, Position destination, boolean supported);
        /**
         * Returns the nearest block-centred spot to {@code destination}, at most {@code radius} blocks away
         * horizontally and {@link #LANDING_HEIGHT} vertically, where a player stands on solid, harmless ground with
         * free space for their feet and head, keeping the destination's facing. Returns null when there is none.
         */
        Position nearestSafe(P player, Position destination, int radius);
        /** Reports whether a toggled ability, {@code fly} or {@code invuln}, is currently active. */
        boolean ability(P player, String ability);
        /**
         * Returns the current value of a player setting, or null when it has none: {@code gamemode}, the held item's
         * custom {@code itemname}, and {@code enchanted} as {@code true} when the held item has any enchantment.
         */
        String current(P player, String setting);
        boolean command(P player, String command);
        void inventory(P viewer, P target);
        String eligibleUnlimitedItem(P player, String name);
        /**
         * Toggles whether the player is vanished and returns the new state. Other players see the vanilla leave
         * message when the player vanishes and the join message when they reappear.
         */
        boolean vanish(P player);
        /** Reports whether the player is currently vanished. */
        boolean vanished(P player);
        boolean canSee(P viewer, P target);
        void message(P player, String prefix, String template, Map<String, String> values);
        /** Runs {@code task} on the game thread after at least {@code millis} milliseconds. */
        void schedule(long millis, Runnable task);
    }

    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9_-]{1,32}");
    /** How far above or below a destination {@link Platform#nearestSafe} looks for a safe spot. */
    public static final int LANDING_HEIGHT = 16;

    /** A configurable response: its {@code backend} message key, standalone fallback, and placeholders. */
    private record Feedback(String key, String fallback, Map<String, String> values) {
        private Feedback(String key, String fallback) {
            this(key, fallback, Map.of());
        }
    }

    /** The standalone fallback for {@code help}: one line per message, so each line closes its own tags. */
    public static final String HELP = String.join("\n",
            "<gray>Basic commands</gray>",
            help(ClickArguments.suggest("/msg ", "/msg <player> <message>", "green"), "Message a player"),
            help(ClickArguments.suggest("/r ", "/r <message>", "green"), "Reply to your last message"),
            help(ClickArguments.suggest("/mail send ", "/mail send <player> <message>", "green"),
                    "Mail an offline player"),
            help(ClickArguments.run("/mail read", "green"), "Read your mail"),
            help(ClickArguments.suggest("/tpa ", "/tpa <player>", "green"), "Ask to teleport to a player"),
            help(ClickArguments.suggest("/tpahere ", "/tpahere <player>", "green"), "Ask a player to come to you"),
            help(ClickArguments.run("/tpaccept", "green") + " <gray>/</gray> " + ClickArguments.run("/tpdeny", "green"),
                    "Answer a teleport request"),
            help(ClickArguments.run("/spawn", "green") + " <gray>/</gray> " + ClickArguments.run("/back", "green"),
                    "Go to spawn, or back to where you were"),
            help(ClickArguments.suggest("/sethome ", "/sethome [name]", "green") + " <gray>/</gray> "
                    + ClickArguments.run("/homes", "green"), "Save a home, then list them"),
            help(ClickArguments.suggest("/home ", "/home [name]", "green"), "Teleport to a home"),
            help(ClickArguments.run("/warps", "green"), "List the server's warps"),
            help(ClickArguments.run("/list", "green") + " <gray>/</gray> " + ClickArguments.suggest("/seen ",
                    "/seen <player>", "green"), "See who is online, or when someone was"),
            help(ClickArguments.run("/playtime", "green"), "See how long you have played"),
            help(ClickArguments.run("/rules", "green"), "Read the server rules"));

    private static String help(String command, String description) {
        return command + " <gray>" + description + "</gray>";
    }

    private static final Feedback BED_MISSING = new Feedback("bed-missing",
            "<red>Your bed is either unset, missing or blocked.</red>");
    private static final Feedback TELEPORTED_BED = new Feedback("teleported-bed",
            "<green>Teleported you to your bed at <coords> in <world>.</green>");
    private static final Feedback SPAWN_MISSING = new Feedback("spawn-missing",
            "<red>This server's spawn could not be found.</red>");
    private static final Feedback TELEPORTED_SPAWN = new Feedback("teleported-spawn",
            "<green>Teleported you to spawn at <coords> in <world>.</green>");
    private static final Feedback LANDING_UNSAFE = new Feedback("landing-unsafe",
            "<red>That destination is not safe, and there is no safe place to land near it.</red>");
    private static final Feedback LANDING_ADJUSTED = new Feedback("landing-adjusted",
            "<yellow>Your destination was not safe, so you landed at the nearest safe spot instead.</yellow>");
    private static final Map<String, String> TOGGLES = Map.ofEntries(
            Map.entry("vanish-enabled", "<green>You are now invisible to other players.</green>"),
            Map.entry("vanish-disabled", "<yellow>You are no longer invisible to other players.</yellow>"),
            Map.entry("vanish-joined", "<green>You joined vanished. Other players were not told you joined.</green>"),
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

    /** Messages for a player that someone else targeted, keyed by the outcome's key plus {@code -received}. */
    private static final Map<String, String> RECEIVED = Map.ofEntries(
            Map.entry("gamemode-complete-received", "<green>Your game mode was set to <new>.</green>"),
            Map.entry("clearinventory-complete-received", "<green>Your inventory was cleared.</green>"),
            Map.entry("walkspeed-complete-received", "<green>Your walking speed was set to <new>.</green>"),
            Map.entry("flyspeed-complete-received", "<green>Your flying speed was set to <new>.</green>"),
            Map.entry("fly-enabled-received", "<green>Your fly mode was enabled.</green>"),
            Map.entry("fly-disabled-received", "<yellow>Your fly mode was disabled.</yellow>"),
            Map.entry("invuln-enabled-received", "<green>Your god mode was enabled.</green>"),
            Map.entry("invuln-disabled-received", "<yellow>Your god mode was disabled.</yellow>"),
            Map.entry("extinguish-received", "<green>You were extinguished.</green>"),
            Map.entry("lightning-received", "<yellow>You have been smitten.</yellow>"),
            Map.entry("exp-given-received", "<green>You received <amount> levels and are now level <new>.</green>"),
            Map.entry("exp-set-received", "<green>Your level was set to <new>.</green>"),
            Map.entry("exp-reset-received", "<green>Your level was reset to 0.</green>"));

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
    private final Clock clock;
    private final boolean networked;
    /** When each player's teleport cooldown ends, in epoch milliseconds. Kept across reconnects. */
    private final Map<UUID, Long> cooldowns = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Warmup> warmups = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * A pending teleport. {@code complete} moves the player when the warmup ends; it is null for a warmup Velocity
     * started, which Velocity confirms with {@link Type#TRAVEL_CHECK} before it moves the player.
     */
    private record Warmup(String token, Position start, long deadline, Runnable complete) {
    }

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
        this.clock = clock;
        this.networked = networked;
        this.requests = new TeleportRequests(clock);
    }

    public void execute(P player, String alias, String[] args) {
        String command = canonical(alias);
        args = implied(player, alias, args);
        if (!settings.get().utilitiesEnabled()) {
            respond(player, "disabled", "<red>Moonbase utilities are currently unavailable on this server.</red>");
            return;
        }
        if (utilities().disabled(command)) {
            respond(player, "command-disabled", "<red>That command is disabled on this server.</red>");
            return;
        }
        if (!allowed(player, command)) {
            respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        String first = args.length == 0 ? "" : args[0];
        if (TARGETED.contains(command)) {
            targeted(player, command, args);
            return;
        }
        try {
            switch (command) {
                case "tpa", "tpahere" -> request(player, first, command.equals("tpahere"), true);
                case "tpaccept", "tpdeny" -> answer(player, first, command.equals("tpaccept"));
                case "tpaall" -> {
                    if (!first.isEmpty() && !platform.allowed(player, "moonbase.command.tpaall.others")) {
                        respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                        return;
                    }
                    P destination = first.isEmpty() ? player : target(player, first);
                    if (destination != null && reserveRequest(player)) {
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
                case "back" -> travel(player, () -> previous(player) == null ? null : previous(player).position(),
                        new Feedback("back-missing", "<red>You have no previous location to return to.</red>"),
                        new Feedback("teleported-back",
                                "<green>Teleported you back to your previous location at <coords> in <world>.</green>"));
                case "world" -> move(player, platform.world(player, first, true),
                        new Feedback("world-missing", "<red>That world does not exist or has no safe place to land.</red>"),
                        new Feedback("teleported-world", "<green>Teleported you to <world> at <coords>.</green>"));
                case "bed" -> travel(player, () -> platform.bed(player), BED_MISSING, TELEPORTED_BED);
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
                case "playtimetop" -> playtimeTop(player, args);
                case "suicide" -> suicide(player);
                case "list" -> list(player);
                case "ping" -> ping(player, first);
                case "compass", "depth", "getpos" -> positionInfo(player, command, first);
                case "itemdb" -> itemInfo(player, first);
                case "give" -> give(player, args);
                case "item" -> {
                    if (itemAllowed(player, args)) {
                        operation(player, player, command, args, new Outcomes(player, 1));
                    }
                }
                case "exp" -> experience(player, args);
                case "more", "hat", "time", "weather", "day", "night", "serverinfo",
                        "itemname", "itemlore", "enchant" -> operation(player, player, command, args, new Outcomes(player, 1));
                case "near" -> nearby(player);
                case "motd" -> lines(player, utilities().motd(), "motd",
                        "<gray>No message of the day has been configured.</gray>");
                case "rules" -> lines(player, utilities().rules(), "rules", "<gray>No rules have been configured.</gray>");
                case "help" -> help(player);
                case "repair" -> gameplay(player, player, command, new Outcomes(player, 1));
                case "enderchest", "workbench", "anvil", "grindstone", "stonecutter", "cartographytable",
                        "smithingtable", "loom", "wastebin" -> openMenu(player, command);
                case "sudo" -> sudo(player, args);
                case "invsee" -> {
                    P target = target(player, first);
                    if (target != null) {
                        platform.inventory(player, target);
                    }
                }
                case "vanish" -> vanish(player, args);
                case "unlimited" -> unlimited(player, first);
                default -> throw new IllegalArgumentException("Unknown utility " + command);
            }
        } catch (IOException failure) {
            respond(player, "storage-error", "<red>Moonbase could not save that change. Please try again or contact an administrator.</red>");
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
                case TELEPORT_SAFE -> {
                    P target = platform.find(UUID.fromString(value));
                    if (target == null) {
                        return null;
                    }
                    Position destination = platform.position(target);
                    Landing landing = landing(player, destination);
                    if (landing == null) {
                        respond(player, LANDING_UNSAFE.key(), LANDING_UNSAFE.fallback());
                        return dev.tkkr.moonbase.link.BackendActions.UNSAFE;
                    }
                    token = teleport(player, landing.position());
                    if (token != null) {
                        landed(player, destination, landing);
                    }
                }
                case LANDING -> {
                    // Velocity asks before moving someone here from another server. The arrival check, which knows the
                    // moving player's game mode and flight, decides; this only spares them a pointless server switch.
                    Position here = platform.position(player);
                    var teleport = utilities().teleport();
                    return !teleport.safeLanding() || platform.safe(player, here, false)
                            || platform.nearestSafe(player, here, teleport.safeLandingRadius()) != null ? "" : null;
                }
                case TELEPORT_POSITION -> token = teleport(player, Position.decode(value));
                case TELEPORT_COORDINATES -> {
                    coordinates(player, value.split(" "));
                    return "";
                }
                case TELEPORT_OFFLINE -> token = teleportOffline(player, UUID.fromString(value));
                case TRAVEL_START -> {
                    if (!cooledDown(player)) {
                        return null;
                    }
                    int delay = warmupSeconds(player);
                    return delay == 0 ? "" : warmup(player, delay, null) + " " + delay * 1000L;
                }
                case TRAVEL_CHECK -> {
                    Warmup warmup = warmups.get(platform.id(player));
                    if (warmup == null || warmup.complete() != null || !warmup.token().equals(value)
                            || cancelled(player, warmup)) {
                        return null;
                    }
                    warmups.remove(platform.id(player), warmup);
                    return "";
                }
                case TRAVEL_DONE -> {
                    startCooldown(player);
                    return "";
                }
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
            logger.accept("Could not read Moonbase logout position: " + failure.getMessage());
            return null;
        }
    }

    public void connected(P player) {
        if (activity != null) {
            activity.connect(platform.id(player), platform.name(player), "local", player, platform.vanished(player));
        }
        if (!networked && settings.get().utilitiesEnabled() && utilities().motdOnJoin() && !utilities().disabled("motd")) {
            utilities().motd().forEach(line -> platform.message(player, "", line, Map.of("name", platform.name(player))));
        }
    }

    /**
     * Reports whether players with {@link #VANISH_JOIN} join this server vanished. Only a standalone server decides
     * this; on a linked network the proxy vanishes them.
     */
    public boolean joinsVanished() {
        return !networked && settings.get().utilitiesEnabled() && !utilities().disabled("vanish");
    }

    /** Tells a player who joined vanished that nobody was told. */
    public void joinedVanished(P player) {
        respond(player, "vanish-joined", TOGGLES.get("vanish-joined"));
    }

    /** Records where the player died for {@code /back}, when the server and the player allow it. */
    public void died(P player) {
        if (settings.get().utilitiesEnabled() && utilities().teleport().backOnDeath()
                && platform.allowed(player, "moonbase.command.back.death")) {
            recordPrevious(player, platform.position(player));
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
            logger.accept("Could not store Moonbase logout position for " + id + ": " + failure.getMessage());
        }
        requests.disconnect(id);
        warmups.remove(id);
        previous.remove(id);
        unlimited.remove(id);
    }

    /** Finds a player who has joined this standalone server by name, or null when none has or when linked. */
    public MailCommands.Recipient known(String name) {
        PlayerActivity.View view = activity == null ? null : activity.find(name);
        return view == null ? null : new MailCommands.Recipient(view.id(), view.name());
    }

    public void checkpointActivity() {
        if (activity != null) {
            try {
                activity.flush();
            } catch (IOException failure) {
                logger.accept("Could not checkpoint Moonbase player activity: " + failure.getMessage());
            }
        }
    }

    public void close() {
        if (activity != null) {
            try {
                activity.close();
            } catch (IOException failure) {
                logger.accept("Could not save Moonbase player activity: " + failure.getMessage());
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
            respond(player, "unlimited-usage", "<red>Hold a placeable block or use "
                    + ClickArguments.suggest("/unlimited ", "/unlimited <item|list|clear>") + ".</red>");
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

    private boolean reserveRequest(P player) {
        long wait = requests.reserve(platform.id(player), platform.allowed(player, TeleportRequests.BYPASS)
                ? 0 : utilities().teleport().requestCooldownSeconds());
        if (wait > 0) {
            respond(player, "request-cooldown", TeleportRequests.COOLDOWN, Map.of("seconds", Long.toString(wait)));
        }
        return wait == 0;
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
        if (confirm && !reserveRequest(player)) {
            return;
        }
        int timeout = utilities().teleport().requestTimeoutSeconds();
        Request request = requests.create(senderId, targetId, here, timeout);
        if (preferences.autoAccept(targetId)) {
            finish(recipient, request, true, true, true);
            return;
        }
        if (confirm) {
            respond(player, "request-sent", "<green>Request sent to <player>.</green>",
                    Map.of("player", platform.name(recipient)));
            respond(player, "request-cancel-hint", "<gray>To cancel this request, type "
                    + ClickArguments.run("/tpacancel <player>", "/tpacancel", "green") + ".</gray>",
                    Map.of("player", platform.name(recipient)));
        }
        respond(recipient, here ? "request-received-here" : "request-received",
                here ? "<yellow><player> has requested that you teleport to them.</yellow>"
                        : "<yellow><player> has requested to teleport to you.</yellow>",
                Map.of("player", platform.name(player)));
        respond(recipient, "request-accept-hint", "<gray>To teleport, type "
                + ClickArguments.run("/tpaccept <player>", "/tpaccept", "green") + ".</gray>",
                Map.of("player", platform.name(player)));
        respond(recipient, "request-deny-hint", "<gray>To deny this request, type "
                + ClickArguments.run("/tpdeny <player>", "/tpdeny", "green") + ".</gray>",
                Map.of("player", platform.name(player)));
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
        UUID destinationId = platform.id(destination);
        String movingName = platform.name(moving);
        travel(moving, () -> {
            P current = platform.find(destinationId);
            return current == null ? null : platform.position(current);
        }, new Feedback("target-unavailable", "<red>That player is not online or cannot be targeted.</red>"),
                new Feedback("teleported-to-player", "<green>Teleported you to <player>.</green>",
                        Map.of("player", platform.name(destination))), () -> {
                    P current = platform.find(destinationId);
                    if (current != null) {
                        respond(current, "landing-unsafe-to-you",
                                "<red><player> could not teleport to you because there is no safe place to land near you.</red>",
                                Map.of("player", movingName));
                    }
                });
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
            if (!platform.allowed(player, "moonbase.command." + command + ".others")) {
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

    /** Toggles vanish, or sets it with {@code on} or {@code off}. Asking for the current state changes nothing. */
    private void vanish(P player, String[] args) {
        Boolean requested = toggleArgument(args);
        if (args.length > 0 && requested == null) {
            respond(player, "vanish-usage", VANISH_USAGE);
            return;
        }
        boolean current = platform.vanished(player);
        boolean hidden = requested == null || requested != current ? platform.vanish(player) : current;
        if (activity != null) {
            activity.hidden(platform.id(player), hidden);
        }
        toggled(player, "vanish", hidden);
    }

    /**
     * Reads an optional {@code on} or {@code off} as the only argument. Returns null for no argument and for anything
     * else, which callers tell apart by the argument count.
     */
    public static Boolean toggleArgument(String[] args) {
        if (args.length != 1) {
            return null;
        }
        return args[0].equalsIgnoreCase("on") ? Boolean.TRUE : args[0].equalsIgnoreCase("off") ? Boolean.FALSE : null;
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
            if (!platform.allowed(player, "moonbase.command." + command + ".others")) {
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
            if (!platform.allowed(player, "moonbase.command.warp.others")) {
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
            List<String> saved = locations.list(namespace).stream().filter(warp -> home || warpAllowed(player, warp)).toList();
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
                if (!utilities().homes().bedOrSpawnFallback()) {
                    respond(player, "home-none", "<red>You have not set a home. Use "
                            + ClickArguments.run("/sethome", "white") + " to set one.</red>");
                } else if (platform.bed(player) == null) {
                    travel(player, () -> spawnPosition(player), SPAWN_MISSING, TELEPORTED_SPAWN);
                } else {
                    travel(player, () -> platform.bed(player), BED_MISSING, TELEPORTED_BED);
                }
                return;
            }
            name = command.equals("home") && saved.size() == 1 ? saved.getFirst() : "home";
        }
        if (command.equals("home") && name.equalsIgnoreCase("bed")) {
            P bedOwner = owner;
            travel(player, () -> platform.bed(bedOwner), BED_MISSING, TELEPORTED_BED);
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
        if (!home && !command.startsWith("set") && !command.startsWith("del") && !warpAllowed(player, name)) {
            respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        String travelerName = platform.name(traveler);
        if (command.startsWith("set")) {
            if (home && same(owner, player) && locations.get(key) == null) {
                int limit = utilities().homes().limit(permission -> platform.allowed(player, permission));
                if (locations.list(namespace).size() >= limit) {
                    respond(player, "home-limit",
                            "<red>You can only set <limit> home(s). Remove one with "
                            + ClickArguments.suggest("/delhome ", "/delhome", "white")
                            + " or replace an existing one.</red>",
                            Map.of("limit", Integer.toString(limit)));
                    return;
                }
            }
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
                respond(player, "renamehome-usage", "<red>Usage: "
                        + ClickArguments.suggest("/renamehome ", "/renamehome [old name] [new name]") + "</red>");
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
            travel(traveler, () -> locations.get(key), missing,
                    new Feedback("teleported-home", "<green>Teleported you to home <home> at <coords> in <world>.</green>", named),
                    QUIETLY);
        } else if (same(traveler, player)) {
            travel(player, () -> locations.get(key), missing,
                    new Feedback("teleported-warp", "<green>Teleported you to warp <warp> at <coords> in <world>.</green>", named),
                    QUIETLY);
        } else if (move(traveler, locations.get(key), missing,
                new Feedback("teleported-warp", "<green>Teleported you to warp <warp> at <coords> in <world>.</green>", named),
                () -> respond(player, "landing-unsafe-other",
                        "<red>There is no safe place for <player> to land at that destination.</red>",
                        Map.of("player", travelerName)), same(traveler, player))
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
            if (!platform.allowed(player, "moonbase.command.spawn.others")) {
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
            respond(player, "spawn-usage", "<red>Usage: " + ClickArguments.suggest("/spawn ", "/spawn [player]")
                    + "</red>");
            return;
        }
        if (same(subject, player)) {
            travel(player, () -> spawnPosition(player), SPAWN_MISSING, TELEPORTED_SPAWN);
        } else if (move(subject, spawnPosition(subject), SPAWN_MISSING, TELEPORTED_SPAWN)) {
            respond(player, "teleported-other-spawn", "<green>Teleported <player> to spawn.</green>",
                    Map.of("player", platform.name(subject)));
        }
    }

    private Position spawnPosition(P player) {
        Position configured = locations.get("spawn");
        return configured == null ? platform.spawn(player) : configured;
    }

    private boolean warpAllowed(P player, String warp) {
        return !utilities().perWarpPermissions()
                || platform.allowed(player, "moonbase.warps." + warp.toLowerCase(Locale.ROOT));
    }

    /**
     * Moves {@code player} with one of their own travel commands, such as {@code /home}, after the teleport cooldown
     * and warmup. {@code destination} is read again when the warmup ends.
     */
    private void travel(P player, Supplier<Position> destination, Feedback missing, Feedback arrived) {
        travel(player, destination, missing, arrived, null);
    }

    /**
     * Moves {@code player} like {@link #travel(Object, Supplier, Feedback, Feedback)}. When {@code unsafe} is not
     * null, the safe-landing check applies: before a warmup starts, so the player does not wait for nothing, and
     * again when it ends. {@code unsafe} runs after the player hears there is nowhere safe to land.
     */
    private void travel(P player, Supplier<Position> destination, Feedback missing, Feedback arrived, Runnable unsafe) {
        if (!cooledDown(player)) {
            return;
        }
        Position planned = destination.get();
        if (planned == null) {
            respond(player, missing.key(), missing.fallback(), missing.values());
            return;
        }
        int delay = warmupSeconds(player);
        if (delay > 0 && unsafe != null && landing(player, planned) == null) {
            respond(player, LANDING_UNSAFE.key(), LANDING_UNSAFE.fallback());
            unsafe.run();
            return;
        }
        Runnable go = () -> {
            if (move(player, destination.get(), missing, arrived, unsafe, true)) {
                startCooldown(player);
            }
        };
        if (delay == 0) {
            go.run();
        } else {
            warmup(player, delay, go);
        }
    }

    /** The {@code unsafe} action for a player's own trip, who hears about it themselves. */
    private static final Runnable QUIETLY = () -> {
    };

    /** A destination that passed the safe-landing check, and whether the player must start flying to stay there. */
    private record Landing(Position position, boolean hover) {
    }

    /**
     * Applies the safe-landing check to {@code destination}: returns it when the player can stand there, or float
     * there because they may fly, else the nearest safe spot, else null. Players in creative or spectator mode, and
     * every player while the check is off, go to the destination unchanged.
     */
    private Landing landing(P player, Position destination) {
        var teleport = utilities().teleport();
        String mode = platform.current(player, "gamemode");
        if (!teleport.safeLanding() || "creative".equals(mode) || "spectator".equals(mode)
                || platform.safe(player, destination, true)) {
            return new Landing(destination, false);
        }
        if (platform.ability(player, "fly") && platform.safe(player, destination, false)) {
            return new Landing(destination, true);
        }
        Position nearest = platform.nearestSafe(player, destination, teleport.safeLandingRadius());
        return nearest == null ? null : new Landing(nearest, false);
    }

    /** Finishes a safe landing: starts the player flying when they need to, and says when the spot moved. */
    private void landed(P player, Position destination, Landing landing) {
        if (landing.hover()) {
            platform.gameplay(player, "hover", 0);
        }
        if (!landing.position().equals(destination)) {
            respond(player, LANDING_ADJUSTED.key(), LANDING_ADJUSTED.fallback());
        }
    }

    /** Tells the player and returns false while their teleport cooldown is running. */
    private boolean cooledDown(P player) {
        Long until = cooldowns.get(platform.id(player));
        long remaining = until == null ? 0 : until - clock.millis();
        if (remaining <= 0 || platform.allowed(player, "moonbase.bypass.teleport_cooldown")) {
            return true;
        }
        respond(player, "teleport-cooldown", "<red>You must wait <seconds> more second(s) before teleporting again.</red>",
                Map.of("seconds", Long.toString((remaining + 999) / 1000)));
        return false;
    }

    private void startCooldown(P player) {
        int seconds = utilities().teleport().cooldownSeconds();
        if (seconds == 0 || platform.allowed(player, "moonbase.bypass.teleport_cooldown")) {
            return;
        }
        long now = clock.millis();
        if (cooldowns.size() >= 256) {
            cooldowns.values().removeIf(until -> until <= now);
        }
        cooldowns.put(platform.id(player), now + seconds * 1000L);
    }

    private int warmupSeconds(P player) {
        int delay = utilities().teleport().delaySeconds();
        return delay == 0 || platform.allowed(player, "moonbase.bypass.teleport_delay") ? 0 : delay;
    }

    /** Starts a warmup, replacing any the player already has, and returns its token. */
    private String warmup(P player, int seconds, Runnable complete) {
        UUID id = platform.id(player);
        Warmup warmup = new Warmup(UUID.randomUUID().toString(), platform.position(player),
                clock.millis() + seconds * 1000L, complete);
        warmups.put(id, warmup);
        Map<String, String> values = Map.of("seconds", Integer.toString(seconds));
        if (utilities().teleport().cancelOnMove()) {
            respond(player, "teleport-warmup-still", "<gray>Teleporting in <seconds> second(s). Don't move.</gray>", values);
        } else {
            respond(player, "teleport-warmup", "<gray>Teleporting in <seconds> second(s).</gray>", values);
        }
        platform.schedule(Math.min(250, seconds * 1000L), () -> sample(id, warmup));
        return warmup.token();
    }

    /** Checks a warmup for movement, finishing it at its deadline. Velocity confirms its own warmups. */
    private void sample(UUID id, Warmup warmup) {
        if (warmups.get(id) != warmup) {
            return;
        }
        P player = platform.find(id);
        if (player == null) {
            warmups.remove(id, warmup);
            return;
        }
        if (cancelled(player, warmup)) {
            return;
        }
        long now = clock.millis();
        if (now < warmup.deadline()) {
            platform.schedule(Math.min(250, warmup.deadline() - now), () -> sample(id, warmup));
        } else if (warmup.complete() != null) {
            warmups.remove(id, warmup);
            warmup.complete().run();
        } else if (now < warmup.deadline() + 10_000) {
            platform.schedule(250, () -> sample(id, warmup));
        } else {
            warmups.remove(id, warmup);
        }
    }

    /** Cancels the warmup and tells the player when they moved during it. */
    private boolean cancelled(P player, Warmup warmup) {
        if (!utilities().teleport().cancelOnMove() || !moved(warmup.start(), platform.position(player))) {
            return false;
        }
        warmups.remove(platform.id(player), warmup);
        respond(player, "teleport-warmup-cancelled", "<red>Teleport cancelled because you moved.</red>");
        return true;
    }

    /** Reports a move off the spot, allowing a jump in place and turning the head. */
    private static boolean moved(Position from, Position to) {
        double x = from.x() - to.x();
        double z = from.z() - to.z();
        return !from.world().equals(to.world()) || x * x + z * z > 0.25 || Math.abs(from.y() - to.y()) > 1.5;
    }

    /** Sends each line of the {@code help} template, with the response prefix on the first. */
    private void help(P player) {
        BackendSettings current = settings.get();
        String[] lines = current.messages().getOrDefault("help", HELP).split("\n", -1);
        Map<String, String> values = Map.of("name", platform.name(player));
        for (int index = 0; index < lines.length; index++) {
            platform.message(player, index == 0 ? current.prefix() : "", lines[index], values);
        }
    }

    private void lines(P player, List<String> lines, String key, String fallback) {
        if (lines.isEmpty()) {
            respond(player, key, fallback);
            return;
        }
        Map<String, String> values = Map.of("name", platform.name(player));
        lines.forEach(line -> platform.message(player, "", line, values));
    }

    /** Checks an {@code /item} or {@code /give} request against the amount limit and item blacklist. */
    private boolean itemAllowed(P player, String[] args) {
        if (args.length == 0) {
            return true;
        }
        int max = utilities().maxItemAmount();
        if (UtilityArguments.itemCount(args) > max) {
            respond(player, "item-limit", "<red>You can only spawn up to <max> items at once.</red>",
                    Map.of("max", Integer.toString(max)));
            return false;
        }
        String id = platform.itemId(player, args[0]);
        if (id != null && utilities().blacklisted(id) && !platform.allowed(player, "moonbase.bypass.item_blacklist")) {
            respond(player, "item-blacklisted", "<red><item> cannot be spawned on this server.</red>", Map.of("item", id));
            return false;
        }
        return true;
    }

    /**
     * Saves the player's position under {@code key}. When it replaces an existing destination, the
     * {@code -moved} variant of the feedback key reports the new location.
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
        respond(player, kind + "-moved", "<green>" + subject + " moved to <coords> in <world>.</green>",
                with(saved.values(), place(current)));
    }

    /** Teleports the player and reports the destination, or the {@code missing} feedback when there is none. */
    private boolean move(P player, Position position, Feedback missing, Feedback arrived) {
        return move(player, position, missing, arrived, null, true);
    }

    /**
     * Teleports the player like {@link #move(Object, Position, Feedback, Feedback)}, applying the safe-landing check
     * when {@code unsafe} is not null. When there is nowhere safe to land, the player hears so if {@code tell} is
     * set, and then {@code unsafe} runs. Leave {@code tell} unset when someone else is moving the player.
     */
    private boolean move(P player, Position position, Feedback missing, Feedback arrived, Runnable unsafe,
                         boolean tell) {
        if (position == null) {
            respond(player, missing.key(), missing.fallback(), missing.values());
            return false;
        }
        Landing landing = unsafe == null ? new Landing(position, false) : landing(player, position);
        if (landing == null) {
            if (tell) {
                respond(player, LANDING_UNSAFE.key(), LANDING_UNSAFE.fallback());
            }
            unsafe.run();
            return false;
        }
        if (teleport(player, landing.position()) != null) {
            respond(player, arrived.key(), arrived.fallback(), with(arrived.values(), place(landing.position())));
            landed(player, position, landing);
            return true;
        }
        respond(player, "teleport-failed", "<red>Unable to teleport to that destination.</red>");
        return false;
    }

    private void nearby(P player) {
        Position center = platform.position(player);
        double radius = utilities().nearRadius();
        List<String> visible = platform.players().stream()
                .filter(other -> !platform.id(other).equals(platform.id(player)) && platform.canSee(player, other))
                .filter(other -> {
                    Position at = platform.position(other);
                    double x = center.x() - at.x();
                    double y = center.y() - at.y();
                    double z = center.z() - at.z();
                    return center.world().equals(at.world()) && x * x + y * y + z * z <= radius * radius;
                }).map(platform::name).sorted().toList();
        respond(player, "nearby", "<gray>Players nearby: <players></gray>",
                Map.of("players", visible.isEmpty() ? "—" : String.join(", ", visible)));
    }

    private void speed(P sender, P player, String command, String[] args, Outcomes outcomes) {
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
                int max = kind.equals("flyspeed") ? utilities().maxFlySpeed() : utilities().maxWalkSpeed();
                if (speed > max && speed <= 10) {
                    outcomes.always(player, "speed-limit", "<red>That speed is too high. The highest allowed is <max>.</red>",
                            Map.of("max", Integer.toString(max)));
                    return;
                }
                if (speed >= 0 && speed <= 10) {
                    Map<String, String> values = Map.of("player", platform.name(player), "new", Integer.toString(speed));
                    boolean changed = platform.gameplay(player, kind, speed / 10.0F);
                    String fallback = kind.equals("flyspeed")
                            ? changed ? "<green>Set flying speed to <new> for <player>.</green>"
                            : "<red>Flying speed could not be changed for <player>.</red>"
                            : changed ? "<green>Set walking speed to <new> for <player>.</green>"
                            : "<red>Walking speed could not be changed for <player>.</red>";
                    String key = kind + (changed ? "-complete" : "-failed");
                    if (!changed) {
                        outcomes.always(player, key, fallback, values);
                        return;
                    }
                    if (!same(sender, player)) {
                        respond(player, key + "-received", RECEIVED.get(key + "-received"), values);
                    } else if (outcomes.tells(player)) {
                        respond(player, key, fallback, values);
                    }
                    outcomes.report(player, key, fallback, values);
                    return;
                }
            }
        } catch (NumberFormatException ignored) {
        }
        if (command.equals("flyspeed")) {
            outcomes.always(player, "flight-speed-usage", "<red>Usage: "
                    + ClickArguments.suggest("/flyspeed ", "/flyspeed <0–10> [player]") + "</red>", Map.of());
        } else {
            outcomes.always(player, "speed-usage", "<red>Usage: "
                    + ClickArguments.suggest("/speed ", "/speed [walk|fly] [0–10] [player]") + "</red>", Map.of());
        }
    }

    private static final Set<String> TARGETED = Set.of("gamemode", "heal", "feed", "rest", "extinguish", "fly",
            "invuln", "clearinventory", "walkspeed", "flyspeed", "speed", "lightning");

    /**
     * Runs a command that accepts an optional target after its own arguments: a player name or
     * unique prefix, {@code @s} or {@code @p} for yourself, or {@code *} for everyone online.
     */
    private void targeted(P sender, String command, String[] args) {
        int arity = switch (command) {
            case "gamemode", "walkspeed", "flyspeed" -> 1;
            case "speed" -> args.length > 0 && Set.of("walk", "fly").contains(args[0].toLowerCase(Locale.ROOT)) ? 2 : 1;
            default -> 0;
        };
        String token = args.length == arity + 1 ? args[arity] : null;
        String[] own = token == null ? args : Arrays.copyOf(args, arity);
        if (command.equals("lightning") && token == null) {
            if (args.length > 0) {
                respond(sender, "lightning-usage", "<red>Usage: "
                        + ClickArguments.suggest("/lightning ", "/lightning [player]") + "</red>");
            } else if (!platform.gameplay(sender, "lightning-sight", 0)) {
                respond(sender, "lightning-missing", "<red>There is no block in your line of sight to strike.</red>");
            }
            return;
        }
        List<P> subjects = token == null ? List.of(sender) : targets(sender, command, token, true);
        if (subjects == null) {
            return;
        }
        Outcomes outcomes = new Outcomes(sender, subjects.size());
        for (P subject : subjects) {
            switch (command) {
                case "gamemode", "rest", "clearinventory" -> operation(sender, subject, command, own, outcomes);
                case "walkspeed", "flyspeed", "speed" -> speed(sender, subject, command, own, outcomes);
                default -> gameplay(sender, subject, command, outcomes);
            }
        }
        outcomes.send();
    }

    /**
     * What one command did to its targets. With one target the sender hears about it at once, as before. With several,
     * the sender gets one message per outcome instead, naming the player when only one shares it and counting the
     * players otherwise; each target other than the sender still gets its own message.
     */
    private final class Outcomes {
        private final P sender;
        private final boolean several;
        private final Map<String, Outcome> collected = new LinkedHashMap<>();

        private record Outcome(String key, String fallback, Map<String, String> values, List<String> players) {
        }

        Outcomes(P sender, int targets) {
            this.sender = sender;
            this.several = targets > 1;
        }

        boolean several() {
            return several;
        }

        /** Whether {@code subject} gets its own message; a sender among several targets gets the summary instead. */
        boolean tells(P subject) {
            return !(several && same(sender, subject));
        }

        /** Tells the sender what happened to {@code subject}. With one target, only when it is someone else. */
        void report(P subject, String key, String fallback, Map<String, String> values) {
            if (several) {
                collect(subject, key, fallback, values);
            } else if (!same(sender, subject)) {
                respond(sender, key, fallback, values);
            }
        }

        /** Tells the sender what happened to {@code subject}, even when it is the sender, such as a failure. */
        void always(P subject, String key, String fallback, Map<String, String> values) {
            if (several) {
                collect(subject, key, fallback, values);
            } else {
                respond(sender, key, fallback, values);
            }
        }

        private void collect(P subject, String key, String fallback, Map<String, String> values) {
            Map<String, String> shared = new TreeMap<>(values);
            shared.remove("player");
            collected.computeIfAbsent(key + shared, ignored -> new Outcome(key, fallback, shared, new ArrayList<>()))
                    .players().add(platform.name(subject));
        }

        /** Sends the collected outcomes. A message without a player, such as a usage error, is sent once. */
        void send() {
            for (Outcome outcome : collected.values()) {
                Map<String, String> values = new HashMap<>(outcome.values());
                values.put("player", outcome.players().size() == 1 ? outcome.players().getFirst()
                        : settings.get().messages().getOrDefault("target-count", "<count> players")
                        .replace("<count>", Integer.toString(outcome.players().size())));
                respond(sender, outcome.key(), outcome.fallback(), values);
            }
            collected.clear();
        }
    }

    /**
     * Resolves a command target. {@code *} and {@code **} select every online player you can see and need
     * {@code moonbase.command.<command>.all}; targeting someone else needs {@code .others} when {@code othersGated}.
     * Returns null after telling the sender why nobody matched.
     */
    private List<P> targets(P sender, String command, String token, boolean othersGated) {
        if (token.equals("*") || token.equals("**")) {
            if (!platform.allowed(sender, "moonbase.command." + command + ".all")) {
                respond(sender, "no-permission", "<red>You do not have permission to do that.</red>");
                return null;
            }
            List<P> everyone = platform.players().stream().filter(other -> platform.canSee(sender, other)).toList();
            if (everyone.isEmpty()) {
                respond(sender, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
                return null;
            }
            return everyone;
        }
        P found = target(sender, token);
        if (found == null) {
            return null;
        }
        if (othersGated && !same(sender, found) && !platform.allowed(sender, "moonbase.command." + command + ".others")) {
            respond(sender, "no-permission", "<red>You do not have permission to do that.</red>");
            return null;
        }
        return List.of(found);
    }

    private void direct(P player, String command, String[] args) {
        if (command.equals("tp") && args.length >= 3) {
            if (platform.allowed(player, "moonbase.command.tppos")) {
                coordinates(player, args);
            } else {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            }
            return;
        }
        PlayerActivity.View known = activity != null && command.equals("tp") && args.length == 1
                ? activity.find(args[0]) : null;
        if (known != null && !known.online() && platform.find(args[0]) == null
                && platform.allowed(player, "moonbase.command.tpoffline")) {
            try {
                offline(player, args);
            } catch (IOException failure) {
                respond(player, "storage-error", "<red>Moonbase could not save that change. Please try again or contact an administrator.</red>");
            }
            return;
        }
        if (command.equals("tpall")) {
            respond(player, "teleporting-all", "<green>Teleporting all players...</green>");
        }
        DirectTeleports.execute(player, command, args, platform.players(), name -> {
            List<P> found = matches(player, name);
            return found.size() == 1 ? found.getFirst() : null;
        }, platform::canSee, this::teleportDisabled,
                platform.allowed(player, "moonbase.command." + command + ".others"), (moving, destination) -> {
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
        respond(player, "coordinate-usage", "<red>Usage: "
                + ClickArguments.suggest("/tppos ", "/tppos [x y z] [yaw pitch] [world]") + "</red>");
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
                        return target == null ? platform.allowed(player, VANISH_SEE) : platform.canSee(player, target);
                    }, platform.allowed(player, "moonbase.command.playtime.others"),
                    (key, fallback, values) -> respond(player, key, fallback, values));
        }
    }

    private void playtimeTop(P player, String[] args) {
        if (activity == null) {
            return;
        }
        ActivityCommands.Messages messages = (key, fallback, values) -> respond(player, key, fallback, values);
        ActivityCommands.TopQuery query = ActivityCommands.top(args, messages);
        if (query != null) {
            int size = utilities().playtimeTopPageSize();
            ActivityCommands.respondTop(activity.ranking(query.server(), query.offset(size), size, platform.id(player)),
                    query, size, messages);
        }
    }

    /** Kills the player as {@code /kill} would, so death messages, drops, and {@code /back} work as usual. */
    private void suicide(P player) {
        if (platform.gameplay(player, "suicide", 0)) {
            respond(player, "suicide", "<gray>You took your own life.</gray>");
        } else {
            respond(player, "suicide-failed", "<red>You cannot die right now.</red>");
        }
    }

    private void list(P player) {
        var visible = platform.players().stream().filter(target -> platform.canSee(player, target)).map(platform::name)
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
        respond(player, "player-list", "<gray>There are <count> players online: <players></gray>",
                Map.of("count", Integer.toString(visible.size()), "players", String.join(", ", visible)));
    }

    /** Reports the player's own latency, or another visible player's with {@code moonbase.command.ping.others}. */
    private void ping(P player, String first) {
        if (first.isEmpty()) {
            respond(player, "ping", PING, Map.of("ping", Integer.toString(platform.ping(player))));
            return;
        }
        if (!platform.allowed(player, "moonbase.command.ping.others")) {
            respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        P target = target(player, first);
        if (target == null) {
            return;
        }
        if (same(player, target)) {
            respond(player, "ping", PING, Map.of("ping", Integer.toString(platform.ping(player))));
        } else {
            respond(player, "ping-other", PING_OTHER,
                    Map.of("player", platform.name(target), "ping", Integer.toString(platform.ping(target))));
        }
    }

    private void positionInfo(P player, String command, String first) {
        P target = player;
        if (!first.isEmpty() && command.equals("getpos")) {
            if (!platform.allowed(player, "moonbase.command.getpos.others")) {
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
        if (args.length < 2) {
            respond(player, "give-usage", "<red>Usage: "
                    + ClickArguments.suggest("/give ", "/give [player|*] [item] [amount]") + "</red>");
            return;
        }
        List<P> recipients = targets(player, "give", args[0], false);
        if (recipients == null) {
            return;
        }
        String[] item = Arrays.copyOfRange(args, 1, args.length);
        if (!itemAllowed(player, item)) {
            return;
        }
        Outcomes outcomes = new Outcomes(player, recipients.size());
        for (P recipient : recipients) {
            Map<String, String> values = Map.of("player", platform.name(recipient), "sender", platform.name(player),
                    "item", itemName(recipient, item[0]), "amount", Integer.toString(UtilityArguments.itemCount(item)));
            if (!platform.operation(recipient, "item", item)) {
                outcomes.always(recipient, "give-failed",
                        "<red>That item does not exist or is disabled, or the amount is not between 1 and 2304.</red>", values);
                break;
            }
            outcomes.always(recipient, "give-complete", "<green>Giving <amount> of <item> to <player>.</green>", values);
            if (!same(player, recipient)) {
                respond(recipient, "give-received", "<green><sender> gave you <amount> × <item>.</green>", values);
            }
        }
        outcomes.send();
    }

    private String itemName(P player, String input) {
        String id = platform.itemId(player, input);
        return id == null ? input : id;
    }

    private void operation(P sender, P player, String command, String[] args, Outcomes outcomes) {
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
                values.put("new", UtilityArguments.mode(args));
                success = "<green>Set game mode to <new> for <player>.</green>";
                failure = "<red>You need to specify a valid player/mode.</red>";
            }
            case "time", "day", "night" -> {
                values.put("new", Long.toString(Math.floorMod(UtilityArguments.time(command, args), 24000)));
                success = switch (command) {
                    case "day" -> "<green>The time was set to day (<new> ticks) in <world>.</green>";
                    case "night" -> "<green>The time was set to night (<new> ticks) in <world>.</green>";
                    default -> "<green>The time was set to <new> ticks in <world>.</green>";
                };
                failure = command.equals("time")
                        ? "<red>Use " + ClickArguments.suggest("/time set ", "/time set", "white")
                                + " with day, noon, night, midnight, or a tick count. Worlds without a day-night "
                                + "cycle cannot change time.</red>"
                        : "<red>This world does not have a day-night cycle.</red>";
            }
            case "weather" -> {
                var weather = UtilityArguments.Weather.parse(args);
                values.put("new", weather == null ? "" : weather.thunder() ? "thunder" : weather.rain() ? "rain" : "clear");
                values.put("duration", weather == null ? "" : Integer.toString(weather.ticks() / 20));
                success = "<green>You set the weather to <new> in <world> for <duration> seconds.</green>";
                failure = "<red>Use " + ClickArguments.suggest("/weather ", "/weather", "white")
                        + " with clear, rain, or thunder, optionally followed by a duration from 1 to 1000000 "
                        + "seconds.</red>";
            }
            case "itemname" -> {
                String previous = platform.current(player, "itemname");
                values.put("old", previous == null ? "its default name" : previous);
                values.put("new", String.join(" ", args));
                if (args.length == 0) {
                    key = "itemname-cleared";
                    success = "<green>You have cleared this item's name (was \"<old>\").</green>";
                } else {
                    success = "<green>You have renamed your held item to \"<new>\".</green>";
                }
                failure = "<red>You need to hold an item to rename it.</red>";
            }
            case "itemlore" -> {
                String action = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
                failure = "<red>Hold an item and use "
                        + ClickArguments.suggest("/itemlore add ", "/itemlore add", "white") + ", "
                        + ClickArguments.suggest("/itemlore set ", "/itemlore set", "white")
                        + " with a line number, or "
                        + ClickArguments.suggest("/itemlore clear", "/itemlore clear", "white")
                        + ". Items can have up to 32 lore lines.</red>";
                switch (action) {
                    case "add" -> {
                        key = "itemlore-added";
                        values.put("new", String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
                        success = "<green>You have added \"<new>\" to your held item's lore.</green>";
                    }
                    case "set" -> {
                        key = "itemlore-set";
                        values.put("line", args.length < 2 ? "" : args[1]);
                        values.put("new", args.length < 3 ? "" : String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                        success = "<green>You have set line <line> of your held item's lore to \"<new>\".</green>";
                    }
                    default -> {
                        key = "itemlore-cleared";
                        success = "<green>You have cleared this item's lore.</green>";
                    }
                }
            }
            case "enchant" -> {
                String enchantment = args.length == 0 ? "" : args[0];
                values.put("enchantment", enchantment);
                values.put("new", args.length < 2 ? "1" : args[1]);
                if ("0".equals(values.get("new"))) {
                    key = "enchant-removed";
                    success = "<green>The enchantment <enchantment> has been removed from your item in hand.</green>";
                } else {
                    success = "<green>The enchantment <enchantment> on your item in hand has been set to level <new>.</green>";
                }
                failure = "<red>That enchantment cannot be applied. Hold a compatible item and use a valid enchantment "
                        + "ID and level.</red>";
            }
            case "clearinventory" -> {
                success = "<green>Cleared all inventory items from <player>.</green>";
                failure = "<red>The inventory of <player> could not be cleared.</red>";
            }
            default -> throw new IllegalArgumentException("Unknown operation " + command);
        }
        if (!platform.operation(player, command, args)) {
            outcomes.always(player, command + "-failed", failure, values);
            return;
        }
        if (outcomes.tells(player)) {
            if (!same(sender, player) && RECEIVED.containsKey(key + "-received")) {
                respond(player, key + "-received", RECEIVED.get(key + "-received"), values);
            } else {
                respond(player, key, success, values);
            }
        }
        if (command.equals("rest")) {
            outcomes.report(player, "rest-other", "<green>Resting <player>.</green>", values);
        } else {
            outcomes.report(player, key, success, values);
        }
    }

    private void experience(P player, String[] args) {
        String action = args.length == 0 ? "show" : switch (args[0].toLowerCase(Locale.ROOT)) {
            case "add" -> "give";
            case "query" -> "show";
            default -> args[0].toLowerCase(Locale.ROOT);
        };
        boolean amountRequired = Set.of("give", "set").contains(action);
        if (!Set.of("show", "reset", "set", "give").contains(action)
                || args.length > (amountRequired ? 3 : 2) || (amountRequired && args.length < 2)) {
            respond(player, "exp-usage", "<red>Usage: "
                    + ClickArguments.suggest("/exp ", "/exp [show|reset|set|give] [player] [levels]") + "</red>");
            return;
        }
        boolean hasTarget = args.length == (amountRequired ? 3 : 2);
        List<P> subjects = hasTarget ? targets(player, "exp", args[1], true) : List.of(player);
        if (subjects == null) {
            return;
        }
        if (!action.equals("show") && !platform.allowed(player, "moonbase.command.exp.change")) {
            respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        String amount = amountRequired ? args[args.length - 1] : "0";
        Outcomes outcomes = new Outcomes(player, subjects.size());
        List<String> levels = new ArrayList<>();
        for (P subject : subjects) {
            String level = Integer.toString(platform.experienceLevel(subject));
            if (action.equals("show")) {
                if (outcomes.several()) {
                    levels.add(platform.name(subject) + " (" + level + ")");
                } else {
                    respond(player, "experience", "<gray><player> is at level <level>.</gray>",
                            Map.of("player", platform.name(subject), "level", level));
                }
                continue;
            }
            if (!platform.operation(subject, "exp", new String[]{action, amount})) {
                outcomes.always(subject, "exp-failed",
                        "<red>Experience levels must be a whole number from 0 to 10000.</red>", Map.of());
                break;
            }
            if (!same(player, subject)) {
                String received = switch (action) {
                    case "give" -> "exp-given-received";
                    case "set" -> "exp-set-received";
                    default -> "exp-reset-received";
                };
                respond(subject, received, RECEIVED.get(received), Map.of("amount", amount,
                        "new", Integer.toString(platform.experienceLevel(subject))));
            }
            if (outcomes.several()) {
                Map<String, String> shared = Map.of("player", platform.name(subject), "amount", amount);
                switch (action) {
                    case "give" -> outcomes.always(subject, "exp-given-all",
                            "<green>Gave <amount> levels to <player>.</green>", shared);
                    case "set" -> outcomes.always(subject, "exp-set-all",
                            "<green>Set the level of <player> to <amount>.</green>", shared);
                    default -> outcomes.always(subject, "exp-reset-all",
                            "<green>Reset the level of <player> to 0.</green>", shared);
                }
                continue;
            }
            Map<String, String> values = Map.of("player", platform.name(subject), "amount", amount,
                    "new", Integer.toString(platform.experienceLevel(subject)));
            switch (action) {
                case "give" -> respond(player, "exp-given",
                        "<green><player> now has level <new> after receiving <amount> levels.</green>", values);
                case "set" -> respond(player, "exp-set",
                        "<green><player> now has level <new>.</green>", values);
                default -> respond(player, "exp-reset",
                        "<green><player> now has level 0.</green>", values);
            }
        }
        if (!levels.isEmpty()) {
            respond(player, "experience-all", "<gray>Experience levels: <players></gray>",
                    Map.of("players", String.join(", ", levels)));
        }
        outcomes.send();
    }

    /** Runs a player-state command on {@code player}, telling {@code sender} when they targeted someone else. */
    private void gameplay(P sender, P player, String command, Outcomes outcomes) {
        String item = command.equals("repair") ? itemName(player, "") : "";
        Map<String, String> named = Map.of("player", platform.name(player), "item", item);
        boolean other = !same(sender, player);
        if (command.equals("repair") && !utilities().repairEnchanted() && "true".equals(platform.current(player, "enchanted"))) {
            outcomes.always(player, "repair-enchanted", "<red>Enchanted items cannot be repaired on this server.</red>", named);
            return;
        }
        if (!platform.gameplay(player, command, 0)) {
            outcomes.always(player, command + "-failed", switch (command) {
                case "fly" -> "<red>Flight could not be toggled for <player>.</red>";
                case "heal" -> "<red><player> could not be healed.</red>";
                case "feed" -> "<red><player>'s hunger could not be restored.</red>";
                case "repair" -> "<red>This item cannot be repaired, or it does not need repairing.</red>";
                case "extinguish" -> "<red>The fire on <player> could not be put out.</red>";
                case "lightning" -> "<red>Lightning could not strike <player>.</red>";
                default -> "<red>Invulnerability could not be toggled for <player>.</red>";
            }, named);
            return;
        }
        switch (command) {
            case "fly", "invuln" -> {
                boolean enabled = platform.ability(player, command);
                String key = command + (enabled ? "-enabled" : "-disabled");
                if (other) {
                    respond(player, key + "-received", RECEIVED.get(key + "-received"), named);
                } else if (outcomes.tells(player)) {
                    toggled(player, command, enabled);
                }
                outcomes.report(player, key, TOGGLES.get(key), named);
            }
            case "heal" -> {
                if (outcomes.tells(player)) {
                    respond(player, "heal-complete", "<green>You have been healed.</green>");
                }
                outcomes.report(player, "heal-other", "<green>Healed <player>.</green>", named);
            }
            case "feed" -> {
                if (outcomes.tells(player)) {
                    respond(player, "feed-complete", "<green>Your appetite was sated.</green>");
                }
                outcomes.report(player, "feed-other", "<green>You satiated the appetite of <player>.</green>", named);
            }
            case "repair" -> respond(player, "repair-complete", "<green>You have successfully repaired your: <item>.</green>", named);
            case "lightning" -> {
                if (outcomes.tells(player)) {
                    respond(player, "lightning-received", RECEIVED.get("lightning-received"), named);
                }
                outcomes.report(player, "lightning-other", "<green>Struck <player> with lightning.</green>", named);
            }
            default -> {
                if (other) {
                    respond(player, "extinguish-received", RECEIVED.get("extinguish-received"), named);
                } else if (outcomes.tells(player)) {
                    respond(player, "extinguish-complete", "<green>You extinguished yourself.</green>");
                }
                outcomes.report(player, "extinguish-other", "<green>You extinguished <player>.</green>", named);
            }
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
            respond(sender, "sudo-usage", "<red>Usage: " + ClickArguments.suggest("/sudo ", "/sudo <player> <command>")
                    + "</red>");
            return;
        }
        P target = target(sender, args[0]);
        if (target == null) {
            return;
        }
        if (platform.allowed(target, "moonbase.sudo.exempt")) {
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

    /**
     * Finds a player {@code viewer} can see: an exact name, {@code @s} or {@code @p} for the viewer,
     * or a name prefix that matches exactly one visible player.
     */
    private P target(P viewer, String name) {
        List<P> matches = matches(viewer, name);
        if (matches.size() == 1) {
            return matches.getFirst();
        }
        if (matches.isEmpty()) {
            respond(viewer, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
        } else {
            respond(viewer, "target-ambiguous", "<red>More than one player matches <name>. Type more of their name.</red>",
                    Map.of("name", name));
        }
        return null;
    }

    /** Returns the exact or {@code @s}/{@code @p} match, else up to two visible players whose names start with {@code name}. */
    private List<P> matches(P viewer, String name) {
        if (name.equalsIgnoreCase("@s") || name.equalsIgnoreCase("@p")) {
            return List.of(viewer);
        }
        P exact = platform.find(name);
        if (exact != null && platform.canSee(viewer, exact)) {
            return List.of(exact);
        }
        String prefix = name.toLowerCase(Locale.ROOT);
        return prefix.isEmpty() ? List.of() : platform.players().stream()
                .filter(other -> platform.canSee(viewer, other)
                        && platform.name(other).toLowerCase(Locale.ROOT).startsWith(prefix)).limit(2).toList();
    }

    /** Maps an alias, such as {@code gm} or {@code v}, to the command that implements it. */
    public static String canonical(String command) {
        return switch (command) {
            case "tpcancel" -> "tpacancel";
            case "tpyes" -> "tpaccept";
            case "tpno" -> "tpdeny";
            case "god", "godmode", "tgm" -> "invuln";
            case "j", "jumpto" -> "jump";
            case "teleport", "tele", "tp2p" -> "tp";
            case "call", "tpask" -> "tpa";
            case "s" -> "tphere";
            case "otp", "offlinetp", "tpoff" -> "tpoffline";
            case "createhome" -> "sethome";
            case "remhome", "rmhome" -> "delhome";
            case "createwarp" -> "setwarp";
            case "remwarp", "rmwarp" -> "delwarp";
            case "return" -> "back";
            case "v" -> "vanish";
            case "ul", "unl" -> "unlimited";
            case "fspeed" -> "flyspeed";
            case "wspeed" -> "walkspeed";
            case "eat" -> "feed";
            case "fix" -> "repair";
            case "ci", "clean", "clear", "clearinvent" -> "clearinventory";
            case "ext" -> "extinguish";
            case "smite", "shock", "strike", "thor" -> "lightning";
            case "ec", "echest" -> "enderchest";
            case "wb", "craft", "wbench" -> "workbench";
            case "carttable" -> "cartographytable";
            case "smithtable" -> "smithingtable";
            case "disposal", "trash", "bin" -> "wastebin";
            case "nearby" -> "near";
            case "online", "playerlist", "plist", "who" -> "list";
            case "pong" -> "ping";
            case "ptop" -> "playtimetop";
            case "height" -> "depth";
            case "direction" -> "compass";
            case "coords", "position", "whereami", "getlocation", "getloc" -> "getpos";
            case "head" -> "hat";
            case "i" -> "item";
            case "iname", "itemrename", "irename" -> "itemname";
            case "lore", "ilore" -> "itemlore";
            case "enchantment" -> "enchant";
            case "xp" -> "exp";
            case "gm", "gmc", "creative", "creativemode", "gms", "survival", "survivalmode", "gma", "adventure",
                 "adventuremode", "gmsp", "sp", "spec", "spectator", "gmt" -> "gamemode";
            case "sun", "rain", "storm" -> "weather";
            case "mem", "memory" -> "serverinfo";
            default -> command;
        };
    }

    /** Adds the argument an alias such as {@code /gmc} or {@code /sun} stands for. */
    private String[] implied(P player, String alias, String[] args) {
        String value = switch (alias) {
            case "gmc", "creative", "creativemode" -> "creative";
            case "gms", "survival", "survivalmode" -> "survival";
            case "gma", "adventure", "adventuremode" -> "adventure";
            case "gmsp", "sp", "spec", "spectator" -> "spectator";
            case "gmt" -> "creative".equals(platform.current(player, "gamemode")) ? "survival" : "creative";
            case "sun" -> "clear";
            case "rain", "storm" -> "rain";
            default -> null;
        };
        if (value == null) {
            return args;
        }
        String[] expanded = new String[args.length + 1];
        expanded[0] = value;
        System.arraycopy(args, 0, expanded, 1, args.length);
        return expanded;
    }

    /**
     * Suggests values for the argument after {@code typed} in {@code alias}: players the sender can see, homes,
     * permitted warps, and fixed choices. Registry slots ({@link CommandSyntax.Kind#ITEM ITEM},
     * {@link CommandSyntax.Kind#ENCHANTMENT ENCHANTMENT}, and {@link CommandSyntax.Kind#WORLD WORLD}) return only
     * their fixed choices; the platform adds the registry entries. Players are offered for a
     * {@link CommandSyntax.Kind#TARGET TARGET} slot only with the command's {@code .others} permission, and {@code *}
     * only for commands that accept it, with their {@code .all} permission.
     */
    public List<String> suggestions(P player, String alias, List<String> typed) {
        CommandSyntax.Slot slot = CommandSyntax.slot(alias, typed);
        if (slot == null) {
            return List.of();
        }
        String command = CommandSyntax.command(alias);
        java.util.ArrayList<String> values = new java.util.ArrayList<>(slot.choices());
        switch (slot.kind()) {
            case PLAYER, TARGET -> {
                if (slot.kind() == CommandSyntax.Kind.PLAYER
                        || platform.allowed(player, "moonbase.command." + command + ".others")) {
                    platform.players().stream().filter(other -> platform.canSee(player, other))
                            .map(platform::name).sorted(String.CASE_INSENSITIVE_ORDER).forEach(values::add);
                    if ((TARGETED.contains(command) || command.equals("exp") || command.equals("give"))
                            && platform.allowed(player, "moonbase.command." + command + ".all")) {
                        values.add("*");
                    }
                }
            }
            case HOME -> values.addAll(locations.list("home/" + platform.id(player) + "/"));
            case WARP -> locations.list("warp/").stream().filter(warp -> warpAllowed(player, warp)).forEach(values::add);
            default -> {
            }
        }
        return values;
    }

    public boolean allowed(P player, String command) {
        return platform.allowed(player, "moonbase.command." + canonical(command));
    }

    private UtilitySettings utilities() {
        return settings.get().utilities();
    }

    private void respond(P player, String key, String fallback) {
        respond(player, key, fallback, Map.of());
    }

    private void respond(P player, String key, String fallback, Map<String, String> values) {
        BackendSettings settings = this.settings.get();
        platform.message(player, settings.prefix(), settings.messages().getOrDefault(key, fallback), values);
    }
}
