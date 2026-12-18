package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.service.RequestAudience;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Describes the arguments each backend command takes, so platforms can show named argument hints and suggest values.
 * A command's {@link #slots(String) slots} name its longest form. Platforms parse the last slot as the rest of the
 * line, so extra arguments still reach the command and get its own usage message. {@link #slot(String, List)} picks the meaning of the
 * next argument from those already typed, because several commands, such as {@code /exp} and {@code /speed}, take an
 * optional argument before a later one. The command itself still validates every argument when it runs.
 */
public final class CommandSyntax {
    /** What a slot accepts, which decides where its suggestions come from. */
    public enum Kind {
        /** Free input with no suggestions, such as a number or a new name. */
        VALUE,
        /** The rest of the line, such as a chat message. Only the last slot may be text. */
        TEXT,
        /** One of the slot's fixed choices. */
        CHOICE,
        /** A visible online player. */
        PLAYER,
        /** A visible online player other than the sender, which needs {@code moonbase.command.<command>.others}. */
        TARGET,
        /** One of the sender's homes. */
        HOME,
        /** A warp the sender may use. */
        WARP,
        /** An item ID from the platform registry. */
        ITEM,
        /** An enchantment ID from the platform registry. */
        ENCHANTMENT,
        /** A loaded world. */
        WORLD,
        /** One or more proxy server names separated by commas, which Brigadier's plain word cannot hold. */
        SERVERS,
        /** A chat group the sender can see. Group names fit a plain word. */
        GROUP,
        /** A player named by a group record, including offline members, invitees and banned players. */
        GROUP_PLAYER,
        /**
         * A chat channel. Standalone servers offer the slot's choices, their fixed channels; Velocity offers the
         * channels it has configured that the sender may use.
         */
        CHANNEL
    }

    public record Slot(String name, Kind kind, List<String> choices) {
        static Slot of(String name, Kind kind) {
            return new Slot(name, kind, List.of());
        }

        static Slot choice(String name, String... choices) {
            return new Slot(name, Kind.CHOICE, List.of(choices));
        }

        /**
         * Reports whether every value of this slot fits Brigadier's plain word: letters, digits, and {@code _-.+}.
         * Item, enchantment, and world IDs contain {@code :}, homes can be {@code player:home}, and coordinates can
         * be relative, so those slots need a platform type that reads any word.
         */
        public boolean plainWord() {
            return switch (kind) {
                case CHOICE, PLAYER, TARGET, VALUE, GROUP, CHANNEL -> !COORDINATES.contains(name);
                default -> false;
            };
        }
    }

    /** The syntax of {@code /moonbase help [command]} on Velocity. */
    public static final String MOONBASE_HELP = "moonbase-help";

    private static final Set<String> COORDINATES = Set.of("x", "y", "z", "yaw|world", "pitch", "player|x", "player|y",
            "player:");

    private static final Slot TARGET = Slot.of("player", Kind.TARGET);
    private static final Slot PLAYER = Slot.of("player", Kind.PLAYER);
    private static final Slot GENERIC = Slot.of("args", Kind.TEXT);
    private static final List<String> MODES = List.of("survival", "creative", "adventure", "spectator");
    private static final List<String> SPEEDS = List.of("0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10");
    private static final List<String> TOGGLE = List.of("on", "off");
    /** Aliases such as {@code /gmc} and {@code /sun} that supply their command's first argument themselves. */
    private static final Set<String> IMPLIED = Set.of("gmc", "creative", "creativemode", "gms", "survival",
            "survivalmode", "gma", "adventure", "adventuremode", "gmsp", "sp", "spec", "spectator", "gmt",
            "sun", "rain", "storm");

    private static final Map<String, List<Slot>> SLOTS = Map.ofEntries(
            Map.entry("gamemode", List.of(new Slot("mode", Kind.CHOICE, MODES), TARGET)),
            Map.entry("heal", List.of(TARGET)),
            Map.entry("feed", List.of(TARGET)),
            Map.entry("rest", List.of(TARGET)),
            Map.entry("extinguish", List.of(TARGET)),
            Map.entry("lightning", List.of(TARGET)),
            Map.entry("fly", List.of(TARGET)),
            Map.entry("invuln", List.of(TARGET)),
            Map.entry("clearinventory", List.of(TARGET)),
            Map.entry("walkspeed", List.of(new Slot("speed", Kind.CHOICE, SPEEDS), TARGET)),
            Map.entry("flyspeed", List.of(new Slot("speed", Kind.CHOICE, SPEEDS), TARGET)),
            Map.entry("speed", List.of(Slot.of("walk|fly|speed", Kind.CHOICE), Slot.of("speed|player", Kind.CHOICE),
                    TARGET)),
            Map.entry("time", List.of(Slot.choice("set|value", "set", "day", "noon", "night", "midnight"),
                    Slot.choice("value", "day", "noon", "night", "midnight"))),
            Map.entry("day", List.of()),
            Map.entry("night", List.of()),
            Map.entry("weather", List.of(Slot.choice("type", "clear", "rain", "thunder"), Slot.of("seconds", Kind.VALUE))),
            Map.entry("give", List.of(Slot.of("player", Kind.PLAYER), Slot.of("item", Kind.ITEM),
                    Slot.of("amount", Kind.VALUE))),
            Map.entry("item", List.of(Slot.of("item", Kind.ITEM), Slot.of("amount", Kind.VALUE))),
            Map.entry("back", List.of(Slot.of("confirmation", Kind.VALUE))),
            Map.entry("bed", List.of(Slot.of("confirmation", Kind.VALUE))),
            Map.entry("discord", List.of(Slot.choice("action", "link", "unlink"))),
            Map.entry("staff", List.of(Slot.choice("control", "vanish", "socialspy"), Slot.choice("state", "on", "off"))),
            Map.entry("itemdb", List.of(Slot.of("item", Kind.ITEM))),
            Map.entry("unlimited", List.of(Slot.of("item|list|clear", Kind.ITEM))),
            Map.entry("exp", List.of(Slot.choice("show|reset|set|give", "show", "reset", "set", "give"),
                    Slot.of("player|levels", Kind.TARGET), Slot.of("levels", Kind.VALUE))),
            Map.entry("enchant", List.of(Slot.of("enchantment", Kind.ENCHANTMENT), Slot.of("level", Kind.VALUE))),
            Map.entry("itemname", List.of(Slot.of("name", Kind.TEXT))),
            Map.entry("home", List.of(Slot.of("home", Kind.HOME))),
            Map.entry("sharehome", List.of(Slot.of("home", Kind.HOME), PLAYER)),
            Map.entry("unsharehome", List.of(Slot.of("home", Kind.HOME), Slot.of("player", Kind.VALUE))),
            Map.entry("sharedhome", List.of(Slot.of("owner", Kind.VALUE), Slot.of("home", Kind.VALUE))),
            Map.entry("sharedhomes", List.of(Slot.of("page", Kind.VALUE))),
            Map.entry("delhome", List.of(Slot.of("home", Kind.HOME))),
            Map.entry("sethome", List.of(Slot.of("name", Kind.VALUE))),
            Map.entry("renamehome", List.of(Slot.of("home", Kind.HOME), Slot.of("name", Kind.VALUE))),
            Map.entry("homes", List.of(Slot.of("player:|page", Kind.VALUE), Slot.of("page", Kind.VALUE))),
            Map.entry("warp", List.of(Slot.of("warp", Kind.WARP), Slot.of("player", Kind.TARGET))),
            Map.entry("delwarp", List.of(Slot.of("warp", Kind.WARP))),
            Map.entry("warpinfo", List.of(Slot.of("warp", Kind.WARP))),
            Map.entry("setwarp", List.of(Slot.of("name", Kind.VALUE))),
            Map.entry("warps", List.of(Slot.of("page", Kind.VALUE))),
            Map.entry("spawn", List.of(TARGET)),
            Map.entry("setspawn", List.of()),
            Map.entry("world", List.of(Slot.of("world", Kind.WORLD))),
            Map.entry("tpa", List.of(PLAYER)),
            Map.entry("tpahere", List.of(PLAYER)),
            Map.entry("tpaall", List.of(TARGET)),
            Map.entry("tpaccept", List.of(PLAYER)),
            Map.entry("tpdeny", List.of(PLAYER)),
            Map.entry("tpacancel", List.of(PLAYER)),
            Map.entry("tpauto", List.of(Slot.of("player|on|off", Kind.TARGET), new Slot("on|off", Kind.CHOICE, TOGGLE))),
            Map.entry("tptoggle", List.of(Slot.of("player|on|off", Kind.TARGET), new Slot("on|off", Kind.CHOICE, TOGGLE))),
            Map.entry("tp", List.of(Slot.of("player|x", Kind.PLAYER), Slot.of("player|y", Kind.PLAYER),
                    Slot.of("z", Kind.VALUE), Slot.of("yaw|world", Kind.WORLD), Slot.of("pitch", Kind.VALUE),
                    Slot.of("world", Kind.WORLD))),
            Map.entry("tpo", List.of(PLAYER, Slot.of("destination", Kind.PLAYER))),
            Map.entry("tphere", List.of(PLAYER)),
            Map.entry("tpohere", List.of(PLAYER)),
            Map.entry("tpall", List.of(PLAYER)),
            Map.entry("tppos", List.of(Slot.of("x", Kind.VALUE), Slot.of("y", Kind.VALUE), Slot.of("z", Kind.VALUE),
                    Slot.of("yaw|world", Kind.WORLD), Slot.of("pitch", Kind.VALUE), Slot.of("world", Kind.WORLD))),
            Map.entry("tpoffline", List.of(Slot.of("player", Kind.VALUE))),
            Map.entry("playtime", List.of(Slot.of("player", Kind.PLAYER), Slot.of("server", Kind.VALUE))),
            Map.entry("playtimetop", List.of(new Slot("server|page", Kind.VALUE, List.of("-today", "-week", "-month")), Slot.of("page", Kind.VALUE))),
            Map.entry("seen", List.of(Slot.of("player", Kind.PLAYER))),
            Map.entry("debug", List.of(PLAYER)),
            Map.entry("network", List.of(Slot.of("page", Kind.VALUE))),
            Map.entry("profile", List.of(Slot.of("player", Kind.PLAYER))),
            Map.entry("whois", List.of(Slot.of("player", Kind.PLAYER))),
            Map.entry("getpos", List.of(TARGET)),
            Map.entry("ping", List.of(TARGET)),
            Map.entry("invsee", List.of(PLAYER)),
            Map.entry("powertool", List.of(Slot.of("command", Kind.TEXT))),
            Map.entry("sudo", List.of(PLAYER, Slot.of("command", Kind.TEXT))),
            Map.entry("message", List.of(PLAYER, Slot.of("message", Kind.TEXT))),
            Map.entry("reply", List.of(Slot.of("message", Kind.TEXT))),
            Map.entry("me", List.of(Slot.of("action", Kind.TEXT))),
            Map.entry("broadcast", List.of(Slot.of("message", Kind.TEXT))),
            Map.entry("serverbroadcast", List.of(Slot.of("servers", Kind.SERVERS), Slot.of("message", Kind.TEXT))),
            Map.entry("global", List.of(Slot.of("message", Kind.TEXT))),
            Map.entry("local", List.of(Slot.of("message", Kind.TEXT))),
            Map.entry("groupchat", List.of(Slot.of("message", Kind.TEXT))),
            Map.entry("ignore", List.of(PLAYER)),
            Map.entry("socialspy", List.of(new Slot("on|off", Kind.CHOICE, TOGGLE))),
            Map.entry("fullbright", List.of(new Slot("on|off", Kind.CHOICE, TOGGLE))),
            Map.entry("afk", List.of(new Slot("on|off", Kind.CHOICE, TOGGLE))),
            Map.entry("vanish", List.of(new Slot("on|off", Kind.CHOICE, TOGGLE))),
            Map.entry("channel", List.of(new Slot("channel", Kind.CHANNEL, List.of("local", "global", "group")), TARGET)),
            Map.entry("clearchat", List.of(new Slot("channel", Kind.CHANNEL, List.of("local", "global")))),
            Map.entry("moonbase", List.of(Slot.choice("command", "help", "reload"), Slot.of("args", Kind.TEXT))),
            Map.entry(MOONBASE_HELP, List.of(Slot.of("command", Kind.VALUE))));

    /**
     * Commands whose first argument chooses a subcommand with its own arguments. Platforms register each subcommand as
     * a literal, so clients show {@code /group invite <player>} rather than one argument list shared by every action.
     */
    private static final Map<String, Map<String, List<Slot>>> BRANCHES = Map.of(
            "settings", settings(),
            "mail", ordered(
                    Map.entry("read", List.of(Slot.of("page", Kind.VALUE))),
                    Map.entry("send", List.of(PLAYER, Slot.of("message", Kind.TEXT))),
                    Map.entry("clear", List.of(Slot.choice("all|read|number", "all", "read")))),
            "itemlore", ordered(
                    Map.entry("add", List.of(Slot.of("text", Kind.TEXT))),
                    Map.entry("set", List.of(Slot.of("line", Kind.VALUE), Slot.of("text", Kind.TEXT))),
                    Map.entry("clear", List.of())),
            "group", ordered(
            Map.entry("create", List.of(Slot.of("name", Kind.VALUE), Slot.of("password", Kind.VALUE))),
            Map.entry("list", List.of(Slot.of("page", Kind.VALUE))),
            Map.entry("members", List.of(Slot.of("page", Kind.VALUE))),
            Map.entry("settings", List.of()),
            Map.entry("voice", List.of(Slot.choice("action", "leave", "list"))),
            Map.entry("homes", List.of(Slot.of("page", Kind.VALUE))),
            Map.entry("home", List.of(Slot.of("name", Kind.VALUE))),
            Map.entry("sethome", List.of(Slot.of("name", Kind.VALUE))),
            Map.entry("delhome", List.of(Slot.of("name", Kind.VALUE))),
            Map.entry("tag", List.of(Slot.of("tag|off", Kind.VALUE))),
            Map.entry("colour", List.of(Slot.choice("colour", "red", "gold", "yellow", "green", "aqua", "blue",
                    "light_purple", "white", "gray", "dark_green", "dark_aqua", "dark_purple", "off"))),
            Map.entry("color", List.of(Slot.of("colour|off", Kind.VALUE))),
            Map.entry("join", List.of(Slot.of("group", Kind.GROUP), Slot.of("password", Kind.VALUE))),
            Map.entry("invite", List.of(PLAYER)),
            Map.entry("accept", List.of(Slot.of("invitation", Kind.GROUP))),
            Map.entry("decline", List.of(Slot.of("invitation", Kind.GROUP))),
            Map.entry("invites", List.of(Slot.choice("setting", "on", "off"))),
            Map.entry("revoke", List.of(Slot.of("player", Kind.GROUP_PLAYER))),
            Map.entry("privacy", List.of(Slot.choice("mode", "public", "password", "invite-only"),
                    Slot.of("password", Kind.VALUE))),
            Map.entry("listing", List.of(Slot.choice("setting", "on", "off"))),
            Map.entry("password", List.of(Slot.of("password", Kind.VALUE))),
            Map.entry("ban", List.of(PLAYER)),
            Map.entry("unban", List.of(Slot.of("player", Kind.GROUP_PLAYER))),
            Map.entry("bans", List.of(Slot.of("page", Kind.VALUE))),
            Map.entry("mine", List.of()),
            Map.entry("switch", List.of(Slot.of("membership", Kind.GROUP))),
            Map.entry("send", List.of(Slot.of("membership", Kind.GROUP), Slot.of("message", Kind.TEXT))),
            Map.entry("rename", List.of(Slot.of("name", Kind.VALUE))),
            Map.entry("disband", List.of(Slot.of("confirmation", Kind.VALUE))),
            Map.entry("kick", List.of(Slot.of("player", Kind.GROUP_PLAYER))),
            Map.entry("promote", List.of(Slot.of("player", Kind.GROUP_PLAYER))),
            Map.entry("demote", List.of(Slot.of("player", Kind.GROUP_PLAYER))),
            Map.entry("transfer", List.of(Slot.of("player", Kind.GROUP_PLAYER))),
            Map.entry("leave", List.of()),
            Map.entry("chat", List.of(Slot.of("message", Kind.TEXT)))));

    private static Map<String, List<Slot>> settings() {
        var entries = new java.util.LinkedHashMap<String, List<Slot>>();
        for (String key : List.of("text", "chat", "gameplay", "friends-settings", "teleport-settings", "notifications")) {
            entries.put(key, List.of());
        }
        var toggle = new Slot("state", Kind.CHOICE, TOGGLE);
        entries.put("textmode", List.of(toggle));
        for (var form : SettingsPanel.FORMS.values()) {
            for (String key : form) {
                entries.put(key, List.of(RequestAudience.supports(key)
                        ? Slot.choice("audience", "anyone", "friends", "group", "both", "off", "on") : toggle));
            }
        }
        entries.put("timeout", List.of(Slot.choice("minutes", "reset")));
        entries.put("threshold", List.of(Slot.choice("percent", "reset")));
        SettingsPanel.CYCLES.forEach((key, choices) -> entries.put(key, List.of(new Slot("value", Kind.CHOICE,
                choices.stream().map(choice -> choice.toLowerCase(Locale.ROOT)).toList()))));
        entries.put("channels", List.of(Slot.of("channel", Kind.VALUE), toggle));
        entries.put("groups", List.of(Slot.of("group", Kind.VALUE), toggle));
        entries.put("trusted", List.of(Slot.choice("action|page", "add", "remove"), Slot.of("player", Kind.VALUE)));
        entries.put("ignored", List.of(Slot.choice("action|page", "remove"), Slot.of("player", Kind.VALUE)));
        entries.put("friends", List.of(Slot.choice("action", "list", "available", "request", "received", "sent",
                "previous", "accept", "decline", "cancel", "forget", "view", "trust", "untrust", "remove"),
                Slot.of("player|page", Kind.VALUE), Slot.of("confirmation", Kind.VALUE)));
        entries.put("invite", List.of(Slot.of("group", Kind.VALUE), Slot.choice("action|page", "send"), Slot.of("player", Kind.VALUE)));
        entries.put("teleport", List.of(Slot.of("page", Kind.VALUE)));
        return java.util.Collections.unmodifiableMap(entries);
    }

    /**
     * Commands whose first argument names another command, which takes that command's own arguments. Velocity builds
     * its {@code /moonbase} subcommands from the commands it registers instead.
     */
    private static final Map<String, Map<String, String>> SUBCOMMANDS = Map.of("moonbase", ordered(
            Map.entry("settings", "settings"), Map.entry("staff", "staff"),
            Map.entry("doctor", "doctor"), Map.entry("debug", "debug"), Map.entry("network", "network"),
            Map.entry("help", "help"), Map.entry("reload", "reload"), Map.entry("channel", "channel"),
            Map.entry("message", "message"), Map.entry("reply", "reply"), Map.entry("me", "me"),
            Map.entry("group", "group"), Map.entry("groupchat", "groupchat"), Map.entry("ignore", "ignore"),
            Map.entry("dmtoggle", "dmtoggle"), Map.entry("broadcast", "broadcast"), Map.entry("clearchat", "clearchat"),
            Map.entry("socialspy", "socialspy"), Map.entry("global", "global"), Map.entry("local", "local"),
            Map.entry("mail", "mail")));

    /** Commands that take no arguments at all. Anything not listed here or in {@link #SLOTS} keeps a free-form tail. */
    private static final Set<String> NO_ARGUMENTS = Set.of("doctor", "reload", "top", "bottom", "jump", "list",
            "near", "motd", "rules", "help", "repair", "more", "hat", "serverinfo", "compass", "depth", "dmtoggle",
            "enderchest", "workbench", "anvil", "grindstone", "stonecutter", "cartographytable", "smithingtable", "loom",
            "wastebin", "suicide", "kittycannon", "powertooltoggle");

    private CommandSyntax() {
    }

    /**
     * Returns the argument slots shown for {@code alias}, in order, or none for a command with
     * {@link #branches(String) branches}, whose slots depend on the subcommand.
     */
    public static List<Slot> slots(String alias) {
        String command = command(alias);
        if (BRANCHES.containsKey(command)) {
            return List.of();
        }
        List<Slot> slots = NO_ARGUMENTS.contains(command) ? List.of() : SLOTS.getOrDefault(command, List.of(GENERIC));
        return IMPLIED.contains(alias) && !slots.isEmpty() ? slots.subList(1, slots.size()) : slots;
    }

    /**
     * Returns the subcommands of {@code alias} in display order, each with the slots that follow it, or an empty map
     * when its arguments are one list from {@link #slots(String)}. {@link #slot(String, List)} still describes every
     * argument, counting the subcommand as the first.
     */
    public static Map<String, List<Slot>> branches(String alias) {
        return BRANCHES.getOrDefault(command(alias), Map.of());
    }

    /**
     * Returns the subcommands of {@code alias} that name other commands, each with the syntax of its arguments, or an
     * empty map. {@link #slot(String, List)} describes their arguments too.
     */
    public static Map<String, String> subcommands(String alias) {
        return SUBCOMMANDS.getOrDefault(command(alias), Map.of());
    }

    /** Returns the command that implements {@code alias}, utility or chat. */
    public static String command(String alias) {
        return ChatCommandNames.COMMANDS.contains(alias) || ChatCommandNames.PROXY_COMMANDS.contains(alias)
                ? ChatCommandNames.canonical(alias) : UtilityCommands.canonical(alias);
    }

    /**
     * Returns what the argument after {@code typed} means for {@code alias}, or null when the command takes no more
     * arguments. A text slot covers every argument after it.
     */
    public static Slot slot(String alias, List<String> typed) {
        String command = command(alias);
        List<String> args = IMPLIED.contains(alias) ? prepend("", typed) : typed;
        int index = args.size();
        String first = args.isEmpty() ? "" : args.getFirst().toLowerCase(Locale.ROOT);
        Map<String, String> subcommands = SUBCOMMANDS.get(command);
        if (subcommands != null && index > 0) {
            String syntax = subcommands.get(first);
            return syntax == null ? null : slot(syntax, args.subList(1, args.size()));
        }
        Map<String, List<Slot>> branches = BRANCHES.get(command);
        if (branches != null) {
            if (index == 0) {
                return new Slot(String.join("|", branches.keySet()), Kind.CHOICE, List.copyOf(branches.keySet()));
            }
            List<Slot> slots = branches.get(first);
            if (slots == null || slots.isEmpty()) {
                return null;
            }
            return index - 1 < slots.size() ? slots.get(index - 1)
                    : slots.getLast().kind() == Kind.TEXT ? slots.getLast() : null;
        }
        switch (command) {
            case "speed" -> {
                boolean typedKind = first.equals("walk") || first.equals("fly");
                if (index == 0) {
                    return new Slot("walk|fly|speed", Kind.CHOICE, concat(List.of("walk", "fly"), SPEEDS));
                }
                if (index == 1 && typedKind) {
                    return new Slot("speed", Kind.CHOICE, SPEEDS);
                }
                return index == (typedKind ? 2 : 1) ? TARGET : null;
            }
            case "time" -> {
                return index == 1 && first.equals("set") ? SLOTS.get("time").get(1) : index == 0 ? SLOTS.get("time").get(0) : null;
            }
            case "exp" -> {
                boolean amount = Set.of("set", "give", "add").contains(first);
                if (index == 1) {
                    return amount ? Slot.of("player|levels", Kind.TARGET) : TARGET;
                }
                return index == 2 && amount ? Slot.of("levels", Kind.VALUE) : index == 0 ? SLOTS.get("exp").getFirst() : null;
            }
            case "unlimited" -> {
                return index == 0 ? new Slot("item|list|clear", Kind.ITEM, List.of("list", "clear")) : null;
            }
            case "tpauto", "tptoggle" -> {
                if (index == 0) {
                    return new Slot("player|on|off", Kind.TARGET, TOGGLE);
                }
                return index == 1 && !TOGGLE.contains(first) ? new Slot("on|off", Kind.CHOICE, TOGGLE) : null;
            }
            case "tp" -> {
                if (index < 2 && !isNumber(first)) {
                    return index == 0 ? new Slot("player|x", Kind.PLAYER, List.of()) : Slot.of("player", Kind.PLAYER);
                }
                return coordinates(index);
            }
            case "tppos" -> {
                return coordinates(index);
            }
            default -> {
                List<Slot> slots = SLOTS.get(command);
                if (slots == null) {
                    return NO_ARGUMENTS.contains(command) ? null : GENERIC;
                }
                if (index < slots.size()) {
                    return slots.get(index);
                }
                return !slots.isEmpty() && slots.getLast().kind() == Kind.TEXT ? slots.getLast() : null;
            }
        }
    }

    private static Slot coordinates(int index) {
        return switch (index) {
            case 0 -> Slot.of("x", Kind.VALUE);
            case 1 -> Slot.of("y", Kind.VALUE);
            case 2 -> Slot.of("z", Kind.VALUE);
            case 3 -> Slot.of("yaw|world", Kind.WORLD);
            case 4 -> Slot.of("pitch", Kind.VALUE);
            case 5 -> Slot.of("world", Kind.WORLD);
            default -> null;
        };
    }

    private static boolean isNumber(String value) {
        return value.matches("[~^]?-?\\d*(\\.\\d+)?") && !value.isEmpty();
    }

    @SafeVarargs
    private static <V> Map<String, V> ordered(Map.Entry<String, V>... entries) {
        var map = new java.util.LinkedHashMap<String, V>();
        for (Map.Entry<String, V> entry : entries) {
            map.put(entry.getKey(), entry.getValue());
        }
        return java.util.Collections.unmodifiableMap(map);
    }

    private static List<String> prepend(String value, List<String> values) {
        return concat(List.of(value), values);
    }

    private static List<String> concat(List<String> first, List<String> second) {
        return java.util.stream.Stream.concat(first.stream(), second.stream()).toList();
    }
}
