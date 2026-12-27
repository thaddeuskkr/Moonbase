package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.service.StandaloneSocialRepository;
import dev.tkkr.moonbase.link.BackendActions.Type;
import dev.tkkr.moonbase.link.BackendSettings;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UtilityCommands<P> extends UtilityContext<P> {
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
            "tpa", "tpahere", "tpaall", "tpaccept", "tpyes", "tpunsafe", "tpdeny", "tpno", "tpacancel", "tpcancel",
            "tpauto", "tptoggle", "tp", "teleport", "tele", "tp2p", "call", "tpask", "tpo", "tphere", "s", "tpohere",
            "tpall", "tpoffline", "otp", "offlinetp", "tpoff", "back", "return", "sudo", "powertool", "pt",
            "powertooltoggle", "ptt", "afk", "fullbright", "vanish", "v");
    /**
     * Vanilla command names Moonbase can take over for players. {@code tp} also covers vanilla's {@code teleport}.
     * The vanilla command stays available as {@code /minecraft:<name>}.
     */
    public static final List<String> VANILLA_OVERRIDES = List.of(
            "gamemode", "give", "time", "weather", "clear", "xp", "enchant", "tp", "list", "help");
    public static final Set<String> NETWORK_ACTIVITY_COMMANDS = Set.of(
            "profile", "playtime", "playtimetop", "ptop", "seen", "list", "online", "playerlist", "plist", "who", "ping", "pong",
            "whois");
    public static final float LIGHTNING_DAMAGE = 5.0F;
    public static final int KITTEN_FLIGHT_TICKS = 20;
    public static final double KITTEN_SPEED = 2.0;
    public static final List<String> COMMANDS = List.of(
            "tpa", "tpahere", "tpaall", "tpaccept", "tpyes", "tpunsafe", "tpdeny", "tpno", "tpacancel", "tpcancel", "tpauto",
            "tptoggle", "tp", "teleport", "tele", "tp2p", "call", "tpask", "tpo", "tphere", "s", "tpohere", "tpall",
            "tpoffline", "otp", "offlinetp", "tpoff", "tppos", "jump", "j", "jumpto", "bottom",
            "sharehome", "unsharehome", "sharedhomes", "sharedhome",
            "home", "sethome", "createhome", "delhome", "remhome", "rmhome", "renamehome", "homes",
            "warp", "setwarp", "createwarp", "delwarp", "remwarp", "rmwarp", "warps", "warpinfo",
            "spawn", "setspawn", "back", "return", "world", "sudo", "powertool", "pt", "powertooltoggle", "ptt",
            "invsee", "afk", "fullbright", "vanish", "v", "unlimited", "ul", "unl",
            "fly", "flyspeed", "fspeed", "walkspeed", "wspeed", "speed", "heal", "feed", "eat", "repair", "fix",
            "extinguish", "ext", "lightning", "smite", "shock", "strike", "thor", "kittycannon", "invuln", "god", "godmode", "tgm",
            "enderchest", "ec", "echest", "workbench", "wb", "craft", "wbench", "anvil", "grindstone", "stonecutter",
            "cartographytable", "carttable", "smithingtable", "smithtable", "loom", "wastebin", "disposal", "trash", "bin",
            "top", "near", "nearby", "bed", "rules", "motd", "help", "suicide",
            "profile", "playtime", "playtimetop", "ptop", "seen", "list", "online", "playerlist", "plist", "who", "ping", "pong",
            "whois",
            "depth", "height", "compass", "direction", "nethercoords", "sit", "sign",
            "getpos", "coords", "position", "whereami", "getlocation", "getloc", "rest", "hat", "head",
            "more", "item", "i", "give", "itemdb", "itemname", "iname", "itemrename", "irename",
            "itemlore", "lore", "ilore", "enchant", "enchantment", "exp", "xp",
            "clearinventory", "ci", "clean", "clear", "clearinvent",
            "gamemode", "gm", "gmc", "creative", "creativemode", "gms", "survival", "survivalmode",
            "gma", "adventure", "adventuremode", "gmsp", "sp", "spec", "spectator", "gmt",
            "time", "day", "night", "weather", "sun", "rain", "storm", "serverinfo", "mem", "memory");

    public static boolean allPlayers(String token) {
        return token.equals("*");
    }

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

        /** Turning to look around does not change the landing spot. */
        public boolean sameSpot(Position other) {
            return other != null && world.equals(other.world) && x == other.x && y == other.y && z == other.z;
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

    /** Movement controls reported by the client, independent of changes in position or velocity. */
    public enum Movement {
        NONE, JUMP, TRAVEL;

        public static Movement of(boolean forward, boolean backward, boolean left, boolean right,
                                  boolean jump, boolean sneak, boolean verticalTravel) {
            if (forward != backward || left != right || (verticalTravel && jump != sneak)) return TRAVEL;
            return jump ? JUMP : NONE;
        }
    }

    public interface Platform<P> {
        default String biome(P player) { return ""; }
        default String dimension(P player) { return position(player).world(); }
        default boolean sit(P player) { return false; }
        default void alert(String id, Alert.Frame frame) {}
        default void actionBar(P player, String text) {}
        default List<Gameplay.Gear> gear(P player) { return List.of(); }
        default void environment(P player, Gameplay previous, Gameplay next) {}
        /** Null means the sight ray missed. A protected sign returns Target.BLOCKED. */
        default SignEditor.Target signTarget(P player) { return null; }
        default void closeDialog(P player) {}
        default boolean dialog(P player, String json) { return false; }
        UUID id(P player);
        String name(P player);
        P find(String name);
        P find(UUID id);
        List<P> players();
        boolean allowed(P player, String permission);
        Position position(P player);
        boolean teleport(P player, Position position);
        void unsafeLanding(P player, String code);
        Position spawn(P player);
        Position world(P player, String name, boolean findSafeLanding);
        Position bed(P player);
        Position top(P player);
        Position bottom(P player);
        Position jump(P player);
        int ping(P player);
        long idleMillis(P player);
        Movement movement(P player);
        void afkChanged(P player, boolean away);
        PlayerStats stats(P player);
        int seaLevel(P player);
        int experienceLevel(P player);
        long time(P player);
        String itemId(P player, String input);
        boolean operation(P player, String command, String[] args);
        /**
         * Applies a player effect: toggles {@code fly} and {@code invuln}, sets {@code flyspeed} and {@code walkspeed},
         * and runs {@code heal}, {@code feed}, {@code repair}, {@code extinguish}, the menus, {@code hover}, which
         * starts a player who may fly flying, and {@code suicide}, which kills the player as {@code /kill} does.
         * {@code lightning} damages only the target without starting fires. {@code lightning-sight} strikes the
         * block in sight with ordinary lightning. {@code kittycannon} launches a kitten with a harmless burst.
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
        /** Show client-only Night Vision, or restore the player's current server effect. */
        void fullbright(P player, boolean enabled);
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
        /** Includes arrivals whose visibility has not been confirmed by the proxy. */
        default boolean concealed(P player) { return vanished(player); }
        void mentionSound(P player);
        boolean canSee(P viewer, P target);
        void message(P player, String prefix, String template, Map<String, String> values);
        /** Runs {@code task} on the game thread after at least {@code millis} milliseconds. */
        void schedule(long millis, Runnable task);
    }

    /** How far above or below a destination {@link Platform#nearestSafe} looks for a safe spot. */
    public static final int LANDING_HEIGHT = 16;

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

    private static final Map<String, String> TOGGLES = Map.ofEntries(
            Map.entry("vanish-enabled", "<green>You are now invisible to other players.</green>"),
            Map.entry("vanish-disabled", "<yellow>You are no longer invisible to other players.</yellow>"),
            Map.entry("vanish-joined", "<green>You joined vanished. Other players were not told you joined.</green>"),
            Map.entry("tpauto-enabled", "<green>You are now automatically approving teleport requests.</green>"),
            Map.entry("tpauto-disabled", "<yellow>Auto-accept for everyone is off. Individual auto-accept settings still apply.</yellow>"),
            Map.entry("tpauto-enabled-other", "<green><player> is now automatically approving teleport requests.</green>"),
            Map.entry("tpauto-disabled-other",
                    "<yellow>Auto-accept for everyone is off for <player>. Individual auto-accept settings still apply.</yellow>"),
            Map.entry("tptoggle-enabled", "<green>You will now receive teleport requests.</green>"),
            Map.entry("tptoggle-disabled", "<yellow>You will no longer receive teleport requests.</yellow>"),
            Map.entry("tptoggle-enabled-other", "<green><player> will now receive teleport requests.</green>"),
            Map.entry("tptoggle-disabled-other", "<yellow><player> will no longer receive teleport requests.</yellow>"),
            Map.entry("fullbright-enabled", "<green>Fullbright enabled.</green>"),
            Map.entry("fullbright-disabled", "<yellow>Fullbright disabled.</yellow>"),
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

    private static final Pattern FIRST_WORD = Pattern.compile("^/?([^ ]+)");
    private final PlayerActivity activity;
    private final AfkTracker afk;
    private record CombatTag<P>(P player, long expires) {}
    private final Map<UUID, CombatTag<P>> combat = new HashMap<>();
    private final GameplayEffects<P> gameplayEffects = new GameplayEffects<>(this);
    private final Map<UUID, Gameplay> linkedGameplay = new HashMap<>();
    /** Shared with StandaloneChat so command and panel changes use the same checkpoint. */
    final StandaloneSocialRepository social;
    private final Set<UUID> fullbright = new java.util.HashSet<>();
    private final java.util.function.Consumer<String> logger;
    private final PowerTools powerTools;
    private final Map<UUID, Set<String>> linkedTools = new HashMap<>();
    private final Map<UUID, Long> lastToolUse = new HashMap<>();
    private final Map<UUID, String> linkedPreferences = new java.util.concurrent.ConcurrentHashMap<>();
    private final TeleportCommands<P> teleports;
    private final LocationCommands<P> destinations;
    public final SignEditor<P> signs = new SignEditor<>(this);
    private final InventoryCommands<P> inventory;

    public UtilityCommands(Platform<P> platform, Supplier<BackendSettings> settings,
                           java.nio.file.Path directory, boolean networked, Clock clock,
                           java.util.function.Consumer<String> logger) throws IOException {
        super(platform, settings, networked, clock);
        social = networked ? null : new StandaloneSocialRepository(directory.resolve("chat-state.properties"));
        powerTools = networked ? null : new PowerTools(directory);
        activity = networked ? null : new PlayerActivity(directory.resolve("player-activity.properties"), clock);
        this.logger = logger;
        this.afk = new AfkTracker(clock);
        teleports = new TeleportCommands<>(this, directory, activity, logger, social);
        destinations = new LocationCommands<>(this, directory, teleports);
        inventory = new InventoryCommands<>(this);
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
        boolean confirmed = TravelDialogs.personal(command) && TravelDialogs.confirmed(args);
        if (confirmed) args = Arrays.copyOfRange(args, 1, args.length);
        if (!confirmed && TravelDialogs.personal(command) && !command.equals("tpaccept") && confirmTravel(player)) {
            confirm(player, TravelDialogs.confirmation(command, args));
            return;
        }
        String first = args.length == 0 ? "" : args[0];
        if (TARGETED.contains(command)) {
            targeted(player, command, args);
            return;
        }
        try {
            switch (command) {
                case "tpa", "tpahere" -> teleports.request(player, first, command.equals("tpahere"), true);
                case "tpaccept", "tpdeny" -> teleports.answer(player, first, command.equals("tpaccept"), confirmed);
                case "tpaall" -> {
                    if (!first.isEmpty() && !platform.allowed(player, "moonbase.command.tpaall.others")) {
                        respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                        return;
                    }
                    P destination = first.isEmpty() ? player : target(player, first);
                    if (destination != null && teleports.reserveRequest(player)) {
                        platform.players().stream().filter(other -> !platform.id(other).equals(platform.id(destination))
                                && platform.canSee(player, other) && platform.canSee(other, destination)
                                && !teleports.teleportDisabled(other))
                                .forEach(other -> teleports.requestTo(destination, other, true, false));
                        respond(player, "request-sent-all", "<green>Teleport request sent to all players...</green>");
                    }
                }
                case "tpunsafe" -> teleports.confirmLanding(player, args.length == 1 ? first : "");
                case "tpacancel" -> teleports.cancel(player, first);
                case "tpauto", "tptoggle" -> teleports.toggle(player, args, command);
                case "tp", "tpo", "tphere", "tpohere", "tpall" -> teleports.direct(player, command, args);
                case "tppos" -> coordinates(player, args);
                case "tpoffline" -> teleports.offline(player, args);
                case "sharehome", "unsharehome", "sharedhomes", "sharedhome" -> destinations.sharing(player, command, args);
                case "home", "sethome", "delhome", "homes", "renamehome" -> destinations.location(player, command, args, true);
                case "warp", "setwarp", "delwarp", "warps", "warpinfo" -> destinations.location(player, command, args, false);
                case "setspawn" -> destinations.save(player, "spawn", new Feedback("spawn-set",
                        "<green>Spawn location set to <coords> in <world>.</green>"));
                case "spawn" -> destinations.spawn(player, args);
                case "back" -> teleports.travel(player, () -> previous(player) == null ? null : previous(player).position(),
                        new Feedback("back-missing", "<red>You have no previous location to return to.</red>"),
                        new Feedback("teleported-back",
                                "<green>Teleported you back to your previous location at <coords> in <world>.</green>"));
                case "world" -> teleports.move(player, platform.world(player, first, true),
                        new Feedback("world-missing", "<red>That world does not exist or has no safe place to land.</red>"),
                        new Feedback("teleported-world", "<green>Teleported you to <world> at <coords>.</green>"));
                case "bed" -> teleports.travel(player, () -> platform.bed(player), BED_MISSING, TELEPORTED_BED);
                case "top" -> teleports.move(player, platform.top(player),
                        new Feedback("top-missing", "<red>There is no safe block to stand on above you.</red>"),
                        new Feedback("teleported-top",
                                "<green>Teleported you to the highest block above you at <coords>.</green>"));
                case "bottom" -> teleports.move(player, platform.bottom(player),
                        new Feedback("bottom-missing", "<red>There is no safe place to stand below you.</red>"),
                        new Feedback("teleported-bottom",
                                "<green>Teleported you to the lowest safe place below you at <coords>.</green>"));
                case "jump" -> teleports.move(player, platform.jump(player),
                        new Feedback("jump-missing", "<red>There is no block in your line of sight to jump to.</red>"),
                        new Feedback("teleported-jump",
                                "<green>Teleported you to the block you were looking at, landing at <coords>.</green>"));
                case "profile", "playtime", "seen", "whois" -> activity(player, command, args);
                case "playtimetop" -> playtimeTop(player, args);
                case "suicide" -> suicide(player);
                case "kittycannon" -> {
                    if (!platform.gameplay(player, command, 0)) {
                        respond(player, "kittycannon-failed", "<red>Could not launch a kitten here.</red>");
                    }
                }
                case "list" -> list(player);
                case "fullbright" -> {
                    if (networked) return;
                    Boolean requested = toggleArgument(args);
                    if (args.length > 0 && requested == null) {
                        respond(player, "toggle-usage", "<red>Add on or off, or leave it out to toggle the current setting.</red>");
                        return;
                    }
                    boolean on = requested != null ? requested : !fullbrightSelected(platform.id(player));
                    setFullbright(player, on).toCompletableFuture().join();
                    toggled(player, command, on);
                }
                case "afk" -> {
                    if (networked) return;
                    UUID id = platform.id(player);
                    if (afk.command(id, args, (key, fallback, values) -> respond(player, key, fallback, values))) {
                        platform.afkChanged(player, away(id));
                    }
                }
                case "ping" -> ping(player, first);
                case "nethercoords" -> netherCoords(player, args);
                case "sit" -> {
                    if (!platform.sit(player)) respond(player, "sit-failed", "<red>Stand on a clear, solid surface to sit.</red>");
                }
                case "compass", "depth", "getpos" -> positionInfo(player, command, first);
                case "itemdb" -> inventory.itemInfo(player, first);
                case "give" -> inventory.give(player, args);
                case "item" -> {
                    if (inventory.itemAllowed(player, args)) {
                        operation(player, player, command, args, new Outcomes(player, 1));
                    }
                }
                case "exp" -> experience(player, args);
                case "more", "hat", "time", "weather", "day", "night", "serverinfo",
                        "itemname", "itemlore", "enchant" -> operation(player, player, command, args, new Outcomes(player, 1));
                case "sign" -> signs.select(player);
                case "near" -> nearby(player);
                case "motd" -> lines(player, utilities().motd(), "motd",
                        "<gray>No message of the day has been configured.</gray>");
                case "rules" -> lines(player, utilities().rules(), "rules", "<gray>No rules have been configured.</gray>");
                case "help" -> help(player);
                case "repair" -> gameplay(player, player, command, new Outcomes(player, 1));
                case "enderchest", "workbench", "anvil", "grindstone", "stonecutter", "cartographytable",
                        "smithingtable", "loom", "wastebin" -> openMenu(player, command);
                case "sudo" -> sudo(player, args);
                case "powertooltoggle" -> {
                    if (!networked) {
                        powerTools.toggle(platform.id(player), (key, fallback, values) -> respond(player, key, fallback, values));
                    }
                }
                case "powertool" -> {
                    if (!networked) {
                        powerTools.edit(platform.id(player), platform.itemId(player, ""), String.join(" ", args),
                                (key, fallback, values) -> respond(player, key, fallback, values));
                    }
                }
                case "invsee" -> {
                    P target = target(player, first);
                    if (target != null) {
                        platform.inventory(player, target);
                    }
                }
                case "vanish" -> vanish(player, args);
                case "unlimited" -> inventory.unlimited(player, first);
                default -> throw new IllegalArgumentException("Unknown utility " + command);
            }
        } catch (IOException failure) {
            respond(player, "storage-error", "<red>Moonbase could not save that change. Please try again or contact an administrator.</red>");
        }
    }

    public UUID recordPrevious(P player, Position position) {
        return teleports.recordPrevious(player, position);
    }

    public Previous previous(P player) {
        return teleports.previous(player);
    }

    public UUID teleport(P player, Position destination) {
        return teleports.teleport(player, destination);
    }

    public void beforeVanish(P player) {
        teleports.beforeVanish(player);
    }

    public UUID teleportOffline(P player, UUID offline) throws IOException {
        return teleports.teleportOffline(player, offline);
    }

    TeleportPreferences teleportPreferences() {
        return teleports.teleportPreferences();
    }

    boolean teleportPreference(P player, String key) {
        return teleports.teleportPreference(player, key);
    }

    void setTeleportPreference(P player, String key, boolean on) throws IOException {
        teleports.setTeleportPreference(player, key, on);
    }

    public void dialogClick(P player, String id, java.util.function.BiFunction<String, String, String> input,
                            StandaloneChat<P> chat, java.util.function.Consumer<String> relay) {
        if (!settings.get().utilitiesEnabled() || platform.find(platform.id(player)) != player) return;
        var selection = dialogs.take(platform.id(player), id, utilities().menu(), input);
        if (selection == null) return;
        if (selection.name().equals("sign")) {
            signs.click(player, selection.arguments(), input);
            return;
        }
        if (selection.name().equals("close")) signs.forget(platform.id(player));
        String message = switch (selection.name()) {
            case "expired" -> "This page has expired. Please reopen it.";
            case "invalid-message" -> "Enter a message of 1–256 characters.";
            case "invalid-password" -> "Use a password of 4–64 characters without spaces.";
            case "invalid" -> "Check the input. Names must use 1–32 letters, numbers, underscores, dots or hyphens.";
            default -> null;
        };
        if (message != null) {
            showDialog(player, new DialogPage(utilities().menu().title(), 1, SettingsDialogs.ROOT).line(message).json());
            return;
        }
        if (!selection.name().equals("settings") || FriendDialogs.finishes(selection.arguments())
                || GroupDialogs.finishes(selection.arguments()) || TeleportMenu.finishes(selection.arguments())) platform.closeDialog(player);
        if (selection.name().equals("close")) return;
        if (networked && selection.proxy()) {
            relay.accept(selection.encode());
            return;
        }
        String section = selection.terminalSection();
        if (section != null && (utilities().menu().label(section) == null
                || !DialogSettings.permitted(section, node -> platform.allowed(player, node)))) {
            respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        if (settings.get().commands().blocks(selection.label(), List.of("moonbase"), node -> platform.allowed(player, node))) {
            respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        if (selection.chat()) {
            if (selection.name().equals("settings")) {
                chat.dialogSettings(player, selection);
            } else {
                chat.execute(player, selection.name(), selection.arguments().toArray(String[]::new), COMMANDS);
            }
        } else {
            execute(player, selection.name(), selection.arguments().toArray(String[]::new));
        }
    }

    boolean homeMenu(P player, String action) {
        var menu = utilities().menu();
        if (!settings.get().utilitiesEnabled() || !menu.enabled() || menu.label("homes") == null) return false;
        DialogPage page = offers(player, "homes")
                ? TravelDialogs.homes(menu.label("homes"), destinations.homes(player), name -> offers(player, name), action)
                : new DialogPage(menu.label("homes"), 1, SettingsDialogs.ROOT).line("Homes are unavailable here.");
        return showDialog(player, page.json());
    }

    PlayerActivity.Ranking ranking(P player, String filter, int offset, int limit) {
        return activity.ranking(filter, offset, limit, platform.id(player));
    }

    List<TeleportMenu.Target> teleportTargets(P sender, UUID only, boolean visit, boolean summon) {
        var targets = new ArrayList<TeleportMenu.Target>();
        UUID requester = platform.id(sender);
        List<P> candidates;
        if (only == null) {
            candidates = platform.players();
        } else {
            P target = platform.find(only);
            if (target == null) return List.of();
            candidates = List.of(target);
        }
        for (P player : candidates) {
            UUID id = platform.id(player);
            if (requester.equals(id) || platform.concealed(player)
                    || !platform.canSee(sender, player) || !platform.canSee(player, sender)) continue;
            if (teleports.teleportDisabled(player)) continue;
            var prefs = localPreferences(id);
            boolean to = visit && teleports.accepts(id, requester, prefs, false);
            boolean here = summon && teleports.accepts(id, requester, prefs, true);
            if (to || here) targets.add(new TeleportMenu.Target(id, platform.name(player), to, here));
        }
        return targets;
    }

    void requestTeleportToPlayer(P player, UUID target, boolean here) {
        if (offers(player, here ? "tpahere" : "tpa")) teleports.requestTo(player, platform.find(target), here, true);
    }

    String lastSeen(UUID target) {
        return ActivityCommands.lastSeen(activity.find(target), activity.now(), utilities().timezone());
    }

    String profileDialog(P player, String name, UUID friend) {
        UUID self = platform.id(player);
        return ActivityCommands.profileDialog(utilities().menu().label("stats"),
                friend != null ? activity.find(friend) : name.isEmpty() ? activity.find(self) : activity.find(name), self, friend, id -> {
                    P target = platform.find(id);
                    return target == null ? platform.allowed(player, VANISH_SEE) : platform.canSee(player, target);
                }, command -> offers(player, command), utilities().timezone(), afk::away, id -> {
                    P target = platform.find(id);
                    return target == null ? null : platform.stats(target);
                });
    }

    String homePreview(P player) {
        return destinations.homePreview(player);
    }

    List<String> groupHomeNames(UUID group) {
        return settings.get().utilitiesEnabled() && utilities().groupHomeLimit() > 0 && !utilities().disabled("group")
                ? destinations.groupHomeNames(group) : List.of();
    }

    boolean groupHome(P player, GroupHome request, java.util.function.BooleanSupplier member) throws IOException {
        return destinations.groupHome(player, request, member, "").isEmpty();
    }

    public boolean coordinates(P player, String[] args) {
        return teleports.coordinates(player, args);
    }

    public boolean isUnlimited(P player, String item) {
        return inventory.isUnlimited(player, item);
    }

    public boolean receives(UUID player, String key) {
        String flags = linkedPreferences.get(player);
        if (flags == null) {
            return !utilities().preferencesOff().contains(key);
        }
        return switch (key) {
            case "deaths" -> flags.charAt(0) == '1';
            case "advancements" -> flags.charAt(1) == '1';
            default -> true;
        };
    }

    public String teleportAction(P player, Type type, String value) {
        try {
            switch (type) {
                case COMBAT_CHECK -> {
                    return combatBlocked(player) ? "blocked" : "clear";
                }
                case GROUP_HOME_NAMES -> {
                    return networked ? String.join(",", groupHomeNames(UUID.fromString(value))) : null;
                }
                case GROUP_HOME -> {
                    String[] fields = value.split("\n", 2);
                    return destinations.groupHome(player, GroupHome.decode(fields[0]), () -> true,
                            fields.length == 2 ? fields[1] : "");
                }
                case DIALOG -> {
                    return settings.get().utilitiesEnabled() && showDialog(player, value) ? "" : null;
                }
                case HOME_ACTION -> {
                    var selection = DialogActions.Selection.parse(value);
                    if (!networked || selection == null || !"homes".equals(selection.terminalSection())
                            || !utilities().menu().enabled() || utilities().menu().label("homes") == null) return null;
                    if (!offers(player, "homes") || settings.get().commands().blocks(selection.label(),
                            List.of("moonbase"), node -> platform.allowed(player, node))) {
                        respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                    } else {
                        execute(player, selection.name(), selection.arguments().toArray(String[]::new));
                    }
                    return "";
                }
                case HOME_MENU -> {
                    return homeMenu(player, value) ? "" : null;
                }
                case MENU -> {
                    String actions = java.util.stream.Stream.of("homes", "warps", "spawn")
                            .filter(name -> offers(player, name)).collect(java.util.stream.Collectors.joining(","));
                    return offers(player, "homes") ? actions + ",preview:" + homePreview(player).replace(", ", " · ") : actions;
                }
                case HELD_ITEM -> {
                    String item = platform.itemId(player, "");
                    return item == null ? "" : item;
                }
                case POWERTOOL_ITEMS -> {
                    Set<String> items = value.isEmpty() ? Set.of() : Set.of(value.split(","));
                    if (!networked || !items.stream().allMatch(PowerTools::validItem)) {
                        return null;
                    }
                    if (items.isEmpty()) linkedTools.remove(platform.id(player));
                    else linkedTools.put(platform.id(player), items);
                    return "";
                }
                case PREFERENCES -> {
                    String[] parts = value.split(":", -1);
                    if (!parts[0].matches("[01]{2,3}|[01]{3,6}1")) return null;
                    Gameplay options = Gameplay.decode(parts);
                    if (options == null) return null;
                    UUID id = platform.id(player);
                    linkedPreferences.put(id, parts[0]);
                    linkedGameplay.put(id, options);
                    if (networked) {
                        boolean away = parts[0].length() >= 7 && parts[0].charAt(6) == '1';
                        if (afk.linked(id, away)) platform.afkChanged(player, away);
                        refreshFullbright(player);
                        refreshGameplay(player);
                    }
                    return "";
                }
                default -> {
                    return teleports.teleportAction(player, type, value);
                }
            }
        } catch (IOException failure) {
            logger.accept("Could not read Moonbase logout position: " + failure.getMessage());
            return null;
        }
    }

    java.util.concurrent.CompletionStage<Void> setFullbright(P player, boolean enabled) {
        return social.setPreference(platform.id(player), "fullbright", enabled).thenRun(() -> refreshFullbright(player));
    }

    void confirm(P player, TravelDialogs.Confirmation confirmation) {
        UUID id = platform.id(player);
        String flags = linkedPreferences.getOrDefault(id, "");
        boolean textMode = networked ? flags.length() >= 6 && flags.charAt(5) == '1'
                : localPreferences(id).getOrDefault("textmode", false);
        confirm(player, confirmation, textMode);
    }

    boolean confirmTravel(P player) {
        UUID id = platform.id(player);
        if (!networked) return teleports.confirmTravel(id);
        String flags = linkedPreferences.get(id);
        return flags != null && flags.length() >= 4 && flags.charAt(3) == '1';
    }

    boolean powerToolsEnabled(UUID id) {
        return powerTools.enabled(id);
    }

    void powerToolsEnabled(UUID id, boolean enabled) throws IOException {
        powerTools.setEnabled(id, enabled);
    }

    boolean fullbrightSelected(UUID id) {
        if (networked) {
            String flags = linkedPreferences.get(id);
            return flags != null && flags.length() >= 3 && flags.charAt(2) == '1';
        }
        return social.preferences(id).toCompletableFuture().join().getOrDefault("fullbright", false);
    }

    // Respawns and vanilla effect updates can replace the client view. Only restore it if we changed it.
    private void refreshFullbright(P player) {
        refreshFullbright(player, fullbrightSelected(platform.id(player)));
    }

    private void refreshFullbright(P player, boolean selected) {
        UUID id = platform.id(player);
        BackendSettings current = settings.get();
        boolean enabled = current.utilitiesEnabled() && !current.utilities().disabled("fullbright") && selected;
        if (enabled && !networked) {
            enabled = allowed(player, "fullbright") && !current.commands().blocks(
                    "fullbright", List.of("moonbase"), permission -> platform.allowed(player, permission));
        }
        if (enabled) {
            fullbright.add(id);
            platform.fullbright(player, true);
        } else if (fullbright.remove(id)) {
            platform.fullbright(player, false);
        }
    }

    /** Called only for positive PvP damage, on the backend game thread. */
    public void combatHit(P attacker, P victim) {
        var current = settings.get();
        int seconds = current.utilities().combatLogSeconds();
        if (!current.utilitiesEnabled() || seconds == 0 || platform.id(attacker).equals(platform.id(victim))) return;
        long expires = clock.millis() + seconds * 1000L;
        tag(attacker, expires);
        tag(victim, expires);
    }

    private void tag(P player, long expires) {
        UUID id = platform.id(player);
        if (platform.find(id) != player || combatExempt(player)) return;
        combat.put(id, new CombatTag<>(player, expires));
        gameplayEffects.countdown(player, expires);
    }

    /** Recheck on the game thread at the point of travel, including after a warmup. */
    public boolean combatBlocked(P player) {
        CombatTag<P> tag = combat.get(platform.id(player));
        if (tag == null || tag.player() != player) return false;
        long remaining = tag.expires() - clock.millis();
        if (remaining <= 0 || !settings.get().utilitiesEnabled() || utilities().combatLogSeconds() == 0
                || combatExempt(player)) return false;
        respond(player, "combat-travel", "<red>You cannot teleport or switch servers for <seconds>s while in combat.</red>",
                Map.of("seconds", Long.toString(Math.ceilDiv(remaining, 1000L))));
        return true;
    }

    private boolean combatExempt(P player) {
        return networked ? linkedGameplay.getOrDefault(platform.id(player), Gameplay.DEFAULT).combat() == Gameplay.Combat.EXEMPT
                : platform.allowed(player, Gameplay.COMBAT_BYPASS);
    }

    /** Run before the server saves the departing player. Consume the tag before death callbacks can re-enter. */
    public void combatLogout(P player) {
        UUID id = platform.id(player);
        var tag = combat.get(id);
        if (tag == null || tag.player() != player) return;
        combat.remove(id);
        var current = settings.get();
        if (clock.millis() < tag.expires() && current.utilitiesEnabled() && current.utilities().combatLogSeconds() > 0
                && !combatExempt(player)) {
            platform.gameplay(player, "suicide", 0);
        }
    }

    public void gameplayTick() {
        signs.expire();
        var current = settings.get();
        if (!combat.isEmpty()) {
            long now = clock.millis();
            boolean disabled = !current.utilitiesEnabled() || current.utilities().combatLogSeconds() == 0;
            combat.values().removeIf(tag -> {
                if (!disabled && now < tag.expires()) return false;
                gameplayEffects.countdown(tag.player(), 0);
                return true;
            });
        }
        if (current.utilitiesEnabled()) gameplayEffects.tick();
        else gameplayEffects.clear();
    }

    private Map<String, Boolean> localPreferences(UUID id) {
        return networked || !settings.get().utilitiesEnabled() ? Map.of() : social.preferences(id).toCompletableFuture().join();
    }

    public boolean gameplayEnabled(P player, String key) {
        return settings.get().utilitiesEnabled() && gameplayEffects.enabled(platform.id(player), key)
                && (!key.equals("sitting") || offers(player, "sit"));
    }

    void refreshGameplay(P player) {
        refreshGameplay(player, localPreferences(platform.id(player)));
    }

    private void refreshGameplay(P player, Map<String, Boolean> prefs) {
        UUID id = platform.id(player);
        Gameplay options = Gameplay.DEFAULT;
        if (settings.get().utilitiesEnabled()) {
            options = networked ? linkedGameplay.getOrDefault(id, Gameplay.DEFAULT)
                    : Gameplay.read(prefs, key -> key.equals("coordinates")
                    ? offers(player, "getpos") : platform.allowed(player, Gameplay.permission(key)), combatExempt(player));
        }
        if (options.combat() == Gameplay.Combat.EXEMPT && combat.remove(id) != null) {
            gameplayEffects.countdown(player, 0);
        }
        gameplayEffects.apply(player, options);
    }

    public boolean away(UUID id) {
        return afk.away(id);
    }

    /** Watch all typed commands, including vanilla ones. Let /afk handle its own toggle. */
    public void commandInput(P player, String command) {
        if (!networked && !CommandAliases.root(command).equals("afk")) recordInput(player);
    }

    void recordInput(P player) {
        if (afk.input(platform.id(player), (key, fallback, values) -> respond(player, key, fallback, values))) {
            platform.afkChanged(player, false);
        }
    }

    /** Capture taps between samples. The periodic checks also cover keys held before a warmup or /afk. */
    public void movementInput(P player, Movement movement) {
        if (movement == Movement.NONE) return;
        afk.movement(platform.id(player));
        if (movement == Movement.TRAVEL) teleports.movementInput(player);
    }

    /** Poll native counters on the game thread. Linked servers leave all AFK decisions to Velocity. */
    public void samplePlayers(java.util.function.BiConsumer<P, PlayerStats.Sample> relay) {
        UtilitySettings current = utilities();
        boolean sample = settings.get().utilitiesEnabled() && (networked || !current.disabled("afk"));
        if (!sample) {
            clearAfk();
            if (!settings.get().utilitiesEnabled() && fullbright.isEmpty()) return;
        }
        for (P player : platform.players()) {
            UUID id = platform.id(player);
            var prefs = localPreferences(id);
            refreshFullbright(player, networked ? fullbrightSelected(id) : prefs.getOrDefault("fullbright", false));
            refreshGameplay(player, prefs);
            if (activity != null && settings.get().utilitiesEnabled()) {
                activity.sample(id, player, "local", platform.stats(player));
            }
            if (!sample) continue;
            boolean held = platform.movement(player) != Movement.NONE;
            if (held) afk.movement(id);
            boolean moved = afk.movedWhileAway(id);
            long idle = held ? 0L : Math.max(0L, platform.idleMillis(player));
            if (networked) {
                relay.accept(player, new PlayerStats.Sample(idle, platform.stats(player), moved));
            } else if (afk.sample(id, idle, moved, Gameplay.afkSeconds(prefs, current.afkSeconds()),
                    (key, fallback, values) -> respond(player, key, fallback, values))) {
                platform.afkChanged(player, away(id));
            }
        }
    }

    public void connected(P player) {
        var prefs = localPreferences(platform.id(player));
        if (!networked) refreshFullbright(player, prefs.getOrDefault("fullbright", false));
        refreshGameplay(player, prefs);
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
        if (combat.remove(platform.id(player)) != null) gameplayEffects.countdown(player, 0);
        if (!settings.get().utilitiesEnabled()) return;
        if (utilities().teleport().backOnDeath() && platform.allowed(player, "moonbase.command.back.death")) {
            recordPrevious(player, platform.position(player));
        }
        UUID id = platform.id(player);
        String flags = linkedPreferences.getOrDefault(id, "");
        boolean show = networked ? flags.length() >= 5 && flags.charAt(4) == '1'
                : social.preferences(id).toCompletableFuture().join().getOrDefault("deathcoords", false);
        if (show && offers(player, "getpos")) {
            respond(player, "death-coordinates", "<yellow>You died at <x>, <y>, <z> in <world>.</yellow>",
                    coordinates(platform.position(player)));
        }
    }

    public void disconnected(P player) {
        UUID id = platform.id(player);
        dialogs.forget(id);
        signs.forget(id);
        linkedPreferences.remove(id);
        linkedGameplay.remove(id);
        combat.remove(id);
        gameplayEffects.forget(id);
        fullbright.remove(id);
        if (afk.forget(id)) platform.afkChanged(player, false);
        if (activity != null) {
            activity.sample(id, player, "local", platform.stats(player));
            activity.disconnect(id, player);
        }
        teleports.disconnect(player);
        inventory.disconnect(id);
        linkedTools.remove(id);
        lastToolUse.remove(id);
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

    private void clearAfk() {
        for (P player : platform.players()) {
            if (afk.forget(platform.id(player))) platform.afkChanged(player, false);
        }
        afk.clear();
    }

    public void close() {
        clearAfk();
        combat.clear();
        gameplayEffects.clear();
        for (UUID id : fullbright) {
            P player = platform.find(id);
            if (player != null) platform.fullbright(player, false);
        }
        fullbright.clear();
        if (activity != null) {
            try {
                activity.close();
            } catch (IOException failure) {
                logger.accept("Could not save Moonbase player activity: " + failure.getMessage());
            }
        }
    }

    /** Linked servers report only the item. Velocity checks the binding and dispatches the command. */
    public boolean usePowerTool(P player, java.util.function.Consumer<String> run,
                                java.util.function.Consumer<String> relay) {
        UUID id = platform.id(player);
        Set<String> items = networked ? linkedTools.get(id) : powerTools.activeForPlayer(id).keySet();
        if (items == null || items.isEmpty()) {
            return false;
        }
        String item = platform.itemId(player, "");
        var config = settings.get();
        if (item == null || !items.contains(item) || !config.utilitiesEnabled() || !config.available("powertool")
                || !networked && (!allowed(player, "powertool") || config.commands().blocks("powertool",
                        List.of("moonbase"), permission -> platform.allowed(player, permission)))) {
            return false;
        }
        long now = clock.millis();
        Long last = lastToolUse.get(id);
        if (last == null || now - last >= 200) {
            lastToolUse.put(id, now);
            if (networked) {
                relay.accept(item);
            } else {
                run.accept(powerTools.forPlayer(id).get(item));
            }
        }
        return true;
    }

    /** Toggles vanish, or sets it with {@code on} or {@code off}. Asking for the current state changes nothing. */
    private void vanish(P player, String[] args) {
        Boolean requested = toggleArgument(args);
        if (args.length > 0 && requested == null) {
            respond(player, "vanish-usage", VANISH_USAGE);
            return;
        }
        boolean current = platform.vanished(player);
        if (!current && !Boolean.FALSE.equals(requested)) beforeVanish(player);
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
        return args.length == 1 ? UtilityArguments.toggle(args[0]) : null;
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

    static final Set<String> TARGETED = Set.of("gamemode", "heal", "feed", "rest", "extinguish", "fly",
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

    private void activity(P player, String command, String[] args) {
        if (activity != null) {
            ActivityCommands.Messages messages = (key, fallback, values) -> {
                if (!key.equals("playtime-boards") || offers(player, "playtimetop")) {
                    respond(player, key, fallback, values);
                }
            };
            java.util.function.Predicate<UUID> visible = id -> {
                P target = platform.find(id);
                return target == null ? platform.allowed(player, VANISH_SEE) : platform.canSee(player, target);
            };
            if (command.equals("profile")) {
                if (ActivityCommands.validate(command, args, messages)) {
                    UUID id = platform.id(player);
                    ActivityCommands.profile(args.length == 0 ? activity.find(id) : activity.find(args[0]), id,
                            visible,
                            name -> offers(player, name), utilities().timezone(), messages, activity.now(),
                            afk::away, target -> {
                                P online = platform.find(target);
                                return online == null ? null : platform.stats(online);
                            });
                }
                return;
            }
            ActivityCommands.execute(activity, platform.id(player), command, args, visible,
                    platform.allowed(player, "moonbase.command.playtime.others"), utilities().timezone(), messages);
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

    private String listLabel(String name) {
        P target = platform.find(name);
        return target != null && away(platform.id(target)) ? name + " [AFK]" : name;
    }

    private void list(P player) {
        var visible = platform.players().stream().filter(target -> platform.canSee(player, target)).map(platform::name)
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
        if (!offers(player, "profile")) {
            respond(player, "player-list", "<gray>There are <count> players online: <players></gray>",
                    Map.of("count", Integer.toString(visible.size()), "players", visible.stream().map(this::listLabel)
                            .collect(java.util.stream.Collectors.joining(", "))));
            return;
        }
        var values = new HashMap<String, String>();
        values.put("count", Integer.toString(visible.size()));
        var names = new java.util.StringJoiner(", ");
        for (int index = 0; index < visible.size(); index++) {
            String key = "player" + index;
            values.put(key, visible.get(index));
            values.put("label" + index, listLabel(visible.get(index)));
            names.add("<click:run_command:\"/profile <" + key + ">\"><label" + index + "></click>");
        }
        BackendSettings current = settings.get();
        String template = current.messages().getOrDefault("player-list",
                "<gray>There are <count> players online: <players></gray>");
        platform.message(player, current.prefix(), template.replace("<players>", names.toString()), values);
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

    private static final java.util.regex.Pattern DECIMAL = java.util.regex.Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)");

    private void netherCoords(P player, String[] args) {
        String source = args.length == 3 ? args[2].toLowerCase(java.util.Locale.ROOT) : platform.dimension(player);
        boolean nether = source.equals("nether") || source.equals("minecraft:the_nether");
        if (args.length == 1 || args.length > 3 || (!nether && !source.equals("overworld") && !source.equals("minecraft:overworld"))) {
            respond(player, "nethercoords-usage", "<yellow>Usage: /nethercoords [x z [overworld|nether]]</yellow>");
            return;
        }
        try {
            if (args.length != 0 && (!DECIMAL.matcher(args[0]).matches() || !DECIMAL.matcher(args[1]).matches())) {
                throw new NumberFormatException();
            }
            Position pos = args.length == 0 ? platform.position(player) : null;
            double x = args.length == 0 ? pos.x() : Double.parseDouble(args[0]);
            double z = args.length == 0 ? pos.z() : Double.parseDouble(args[1]);
            if (!(Math.abs(x) <= 30000000 && Math.abs(z) <= 30000000)) throw new NumberFormatException();
            double scale = nether ? 8.0 : 0.125;
            respond(player, "nethercoords", "<gray><world> X/Z: <aqua><x>, <z></aqua></gray>",
                    Map.of("world", nether ? "Overworld" : "Nether",
                            "x", Long.toString((long) Math.floor(x * scale)),
                            "z", Long.toString((long) Math.floor(z * scale))));
        } catch (NumberFormatException invalid) {
            respond(player, "nethercoords-usage", "<yellow>Usage: /nethercoords [x z [overworld|nether]]</yellow>");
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
                String heading = GameplayEffects.heading(position.yaw());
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
        values.put("item", inventory.itemName(player, ""));
        String key = command + "-complete";
        String success;
        String failure;
        switch (command) {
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
            default -> {
                var result = inventory.describe(player, command, args, values);
                key = result.key();
                success = result.success();
                failure = result.failure();
            }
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
        String item = command.equals("repair") ? inventory.itemName(player, "") : "";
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
            case "pt" -> "powertool";
            case "ptt" -> "powertooltoggle";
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
    List<String> suggestions(P player, String alias, List<String> typed) {
        var slot = CommandSyntax.slot(alias, typed);
        return slot == null ? List.of() : suggestions(player, alias, typed, "", slot);
    }

    public List<String> suggestions(P player, String alias, List<String> typed, String partial, CommandSyntax.Slot slot) {
        String command = CommandSyntax.command(alias);
        if (!typed.isEmpty()) {
            command = CommandSyntax.subcommands(alias).getOrDefault(typed.getFirst().toLowerCase(Locale.ROOT), command);
        }
        java.util.ArrayList<String> values = new java.util.ArrayList<>(slot.choices());
        if (slot.chat()) values.addAll(ChatTokens.suggestions(partial));
        if (command.equals("alert") && !networked) values.removeIf(value -> value.contains("discord"));
        switch (slot.kind()) {
            case CHOICE -> {
                if (command.equals("exp") && !platform.allowed(player, "moonbase.command.exp.change")) {
                    values.retainAll(List.of("show", "query"));
                } else if (command.equals("walkspeed") || command.equals("flyspeed") || command.equals("speed")) {
                    boolean fly = command.equals("flyspeed") || !typed.isEmpty() && typed.getFirst().equalsIgnoreCase("fly");
                    int max = fly ? utilities().maxFlySpeed() : utilities().maxWalkSpeed();
                    values.removeIf(value -> Character.isDigit(value.charAt(0)) && Integer.parseInt(value) > max);
                }
            }
            case PLAYER, TARGET -> {
                boolean others = slot.kind() == CommandSyntax.Kind.PLAYER && !command.equals("playtime")
                        || platform.allowed(player, "moonbase.command." + command + ".others");
                if (others) {
                    boolean excludeSelf = command.equals("sharehome") || command.equals("tpa") || command.equals("tpahere");
                    platform.players().stream().filter(other -> (!excludeSelf || !same(player, other)) && platform.canSee(player, other))
                            .map(platform::name).sorted(String.CASE_INSENSITIVE_ORDER).forEach(values::add);
                } else if (command.equals("playtime")) {
                    values.add(platform.name(player));
                }
                if ((TARGETED.contains(command) || command.equals("exp") || command.equals("give")
                        || command.equals("channel") && others)
                        && platform.allowed(player, "moonbase.command." + command + ".all")) {
                    values.add("*");
                }
            }
            case SHARE -> values.addAll(destinations.shareSuggestions(player, command.equals("sharedhome"),
                    CommandSyntax.travelArguments(command, typed)));
            case VALUE -> {
                if (slot.name().startsWith("server")) values.add("local");
            }
            case HOME -> values.addAll(destinations.homeSuggestions(player, command, partial));
            case WARP -> values.addAll(destinations.warps(player));
            default -> {
            }
        }
        return values;
    }
}
