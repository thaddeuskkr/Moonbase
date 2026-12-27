package dev.tkkr.moonbase.utility;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Operator settings for the utility commands. Velocity distributes them to linked backends, and standalone backends
 * read them from {@code config.yml}. Both use the property names in {@link #write} and {@link #read}.
 */
public record UtilitySettings(Set<String> disabledCommands, Teleport teleport, Homes homes, boolean perWarpPermissions,
                              int nearRadius, int maxWalkSpeed, int maxFlySpeed, int maxItemAmount,
                              Set<String> itemBlacklist, boolean repairEnchanted, List<String> motd, List<String> rules,
                              boolean motdOnJoin, Mail mail, int playtimeTopPageSize, int groupInviteMinutes,
                              int groupHomeLimit, Set<String> preferencesOff, ZoneId timezone, int afkSeconds,
                              int combatLogSeconds, Set<String> sitBlocks, DialogSettings menu) {
    private static final Pattern TIER = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern RESOURCE_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final int MAX_ITEM_AMOUNT = 36 * 64;

    public static final UtilitySettings DEFAULTS = new UtilitySettings(Set.of(),
            new Teleport(60, 5, 0, true, 0, true, true, 3), new Homes(3, Map.of(), true), false,
            200, 10, 10, MAX_ITEM_AMOUNT, Set.of(), true, List.of("<gray>Welcome, <name>!</gray>"), List.of(), false,
            new Mail(50, 10, 30, 5), 10, 1440, 2, Set.of(), ZoneId.of("UTC"), 300, 15,
            Set.of("stairs", "slabs", "carpets"), DialogSettings.DEFAULTS);

    /**
     * {@code delaySeconds} is the warmup before a player's own travel command moves them, and {@code cooldownSeconds}
     * the wait between those teleports. With {@code safeLanding}, accepted teleport requests, homes, and warps check
     * the destination and move a player to the nearest safe spot within {@code safeLandingRadius} blocks, or wait for the traveler to confirm.
     */
    public record Teleport(int requestTimeoutSeconds, int requestCooldownSeconds, int delaySeconds,
                           boolean cancelOnMove, int cooldownSeconds,
                           boolean backOnDeath, boolean safeLanding, int safeLandingRadius) {
        public Teleport {
            range("teleport.request-timeout-seconds", requestTimeoutSeconds, 5, 600);
            range("teleport.request-cooldown-seconds", requestCooldownSeconds, 0, 3600);
            range("teleport.delay-seconds", delaySeconds, 0, 60);
            range("teleport.cooldown-seconds", cooldownSeconds, 0, 3600);
            range("teleport.safe-landing-radius", safeLandingRadius, 0, 16);
        }
    }

    /**
     * Offline mail limits: the most unread and read messages a mailbox keeps, the most of them from one sender, the
     * days a message is kept ({@code 0} keeps it until it is cleared), and the wait between a player's messages.
     */
    public record Mail(int maxMessages, int maxPerSender, int expiryDays, int sendCooldownSeconds) {
        public Mail {
            range("mail.max-messages", maxMessages, 1, 500);
            range("mail.max-per-sender", maxPerSender, 1, 500);
            range("mail.expiry-days", expiryDays, 0, 3650);
            range("mail.send-cooldown-seconds", sendCooldownSeconds, 0, 3600);
        }
    }

    /** {@code limits} maps a tier, granted as {@code moonbase.homes.<tier>}, to the number of homes it allows. */
    public record Homes(int defaultLimit, Map<String, Integer> limits, boolean bedOrSpawnFallback) {
        public Homes {
            range("homes.default-limit", defaultLimit, 0, 1000);
            limits.forEach((tier, limit) -> {
                if (tier == null || !TIER.matcher(tier).matches()) {
                    throw new IllegalArgumentException("homes.limits tier " + tier
                            + " must be 1-32 lowercase letters, numbers, underscores, or hyphens");
                }
                if (limit == null) {
                    throw new IllegalArgumentException("homes.limits." + tier + " must be a number");
                }
                range("homes.limits." + tier, limit, 0, 1000);
            });
            limits = Map.copyOf(limits);
        }

        /**
         * The number of homes a player may have: the highest of the default and every tier they hold, or
         * {@link Integer#MAX_VALUE} with {@code moonbase.homes.unlimited}.
         */
        public int limit(Predicate<String> permitted) {
            if (permitted.test("moonbase.homes.unlimited")) {
                return Integer.MAX_VALUE;
            }
            int limit = defaultLimit;
            for (var tier : limits.entrySet()) {
                if (tier.getValue() > limit && permitted.test("moonbase.homes." + tier.getKey())) {
                    limit = tier.getValue();
                }
            }
            return limit;
        }
    }

    public UtilitySettings {
        disabledCommands = disabledCommands.stream().map(name -> name.strip().toLowerCase(Locale.ROOT))
                .map(name -> {
                    if (!UtilityCommands.COMMANDS.contains(name)) {
                        throw new IllegalArgumentException("disabled-commands cannot include " + name
                                + "; it is not a Moonbase utility command");
                    }
                    return UtilityCommands.canonical(name);
                }).collect(Collectors.toUnmodifiableSet());
        range("near-radius", nearRadius, 1, 1000);
        range("max-walk-speed", maxWalkSpeed, 1, 10);
        range("max-fly-speed", maxFlySpeed, 1, 10);
        range("max-item-amount", maxItemAmount, 1, MAX_ITEM_AMOUNT);
        itemBlacklist = itemBlacklist.stream().map(UtilitySettings::itemId).collect(Collectors.toUnmodifiableSet());
        sitBlocks = sitBlocks.stream().map(UtilitySettings::seatId).collect(Collectors.toUnmodifiableSet());
        motd = lines("motd", motd);
        rules = lines("rules", rules);
        java.util.Objects.requireNonNull(mail, "mail");
        java.util.Objects.requireNonNull(menu, "settings-menu");
        java.util.Objects.requireNonNull(timezone, "timezone");
        preferencesOff = Set.copyOf(preferencesOff);
        if (!SettingsPanel.NOTICES.containsAll(preferencesOff)) {
            throw new IllegalArgumentException("Unknown notice in preferences-off");
        }
        range("afk-seconds", afkSeconds, 0, 86400);
        range("combat-log-seconds", combatLogSeconds, 0, 3600);
        range("group-home-limit", groupHomeLimit, 0, 100);
        range("group-invite-minutes", groupInviteMinutes, 1, 525600);
        range("playtime-top-page-size", playtimeTopPageSize, 1, 50);
    }

    /** Reports whether {@code command}, or the command it is an alias of, is disabled. */
    public boolean disabled(String command) {
        return !disabledCommands.isEmpty() && disabledCommands.contains(UtilityCommands.canonical(command.toLowerCase(Locale.ROOT)));
    }

    /** Reports whether the namespaced item ID, such as {@code minecraft:bedrock}, cannot be spawned. */
    public boolean blacklisted(String item) {
        return itemBlacklist.contains(item.toLowerCase(Locale.ROOT));
    }

    /** Writes these settings as flat property names, such as {@code teleport.delay-seconds}. */
    public void write(Properties values) {
        values.setProperty("disabled-commands", String.join(",", new TreeSet<>(disabledCommands)));
        values.setProperty("teleport.request-timeout-seconds", Integer.toString(teleport.requestTimeoutSeconds()));
        values.setProperty("teleport.request-cooldown-seconds", Integer.toString(teleport.requestCooldownSeconds()));
        values.setProperty("teleport.delay-seconds", Integer.toString(teleport.delaySeconds()));
        values.setProperty("teleport.cancel-on-move", Boolean.toString(teleport.cancelOnMove()));
        values.setProperty("teleport.cooldown-seconds", Integer.toString(teleport.cooldownSeconds()));
        values.setProperty("teleport.back-on-death", Boolean.toString(teleport.backOnDeath()));
        values.setProperty("teleport.safe-landing", Boolean.toString(teleport.safeLanding()));
        values.setProperty("teleport.safe-landing-radius", Integer.toString(teleport.safeLandingRadius()));
        values.setProperty("homes.default-limit", Integer.toString(homes.defaultLimit()));
        homes.limits().forEach((tier, limit) -> values.setProperty("homes.limit." + tier, Integer.toString(limit)));
        values.setProperty("homes.bed-or-spawn-fallback", Boolean.toString(homes.bedOrSpawnFallback()));
        values.setProperty("warps.per-warp-permissions", Boolean.toString(perWarpPermissions));
        values.setProperty("near-radius", Integer.toString(nearRadius));
        values.setProperty("max-walk-speed", Integer.toString(maxWalkSpeed));
        values.setProperty("max-fly-speed", Integer.toString(maxFlySpeed));
        values.setProperty("max-item-amount", Integer.toString(maxItemAmount));
        values.setProperty("item-blacklist", String.join(",", new TreeSet<>(itemBlacklist)));
        values.setProperty("repair-enchanted", Boolean.toString(repairEnchanted));
        values.setProperty("motd", String.join("\n", motd));
        values.setProperty("rules", String.join("\n", rules));
        values.setProperty("motd-on-join", Boolean.toString(motdOnJoin));
        values.setProperty("mail.max-messages", Integer.toString(mail.maxMessages()));
        values.setProperty("mail.max-per-sender", Integer.toString(mail.maxPerSender()));
        values.setProperty("mail.expiry-days", Integer.toString(mail.expiryDays()));
        values.setProperty("mail.send-cooldown-seconds", Integer.toString(mail.sendCooldownSeconds()));
        values.setProperty("sit-blocks", String.join(",", new TreeSet<>(sitBlocks)));
        menu.write(values);
        values.setProperty("afk-seconds", Integer.toString(afkSeconds));
        values.setProperty("combat-log-seconds", Integer.toString(combatLogSeconds));
        values.setProperty("timezone", timezone.getId());
        values.setProperty("preferences-off", String.join(",", new TreeSet<>(preferencesOff)));
        values.setProperty("group-home-limit", Integer.toString(groupHomeLimit));
        values.setProperty("group-invite-minutes", Integer.toString(groupInviteMinutes));
        values.setProperty("playtime-top-page-size", Integer.toString(playtimeTopPageSize));
    }

    /** Reads settings written by {@link #write}, using the default for each missing property. */
    public static UtilitySettings read(Properties values) {
        UtilitySettings defaults = DEFAULTS;
        Map<String, Integer> limits = new TreeMap<>();
        for (String key : values.stringPropertyNames()) {
            if (key.startsWith("homes.limit.")) {
                limits.put(key.substring("homes.limit.".length()), number(values, key, 0));
            }
        }
        return new UtilitySettings(list(values.getProperty("disabled-commands", "")),
                new Teleport(number(values, "teleport.request-timeout-seconds", defaults.teleport.requestTimeoutSeconds()),
                        number(values, "teleport.request-cooldown-seconds", defaults.teleport.requestCooldownSeconds()),
                        number(values, "teleport.delay-seconds", defaults.teleport.delaySeconds()),
                        flag(values, "teleport.cancel-on-move", defaults.teleport.cancelOnMove()),
                        number(values, "teleport.cooldown-seconds", defaults.teleport.cooldownSeconds()),
                        flag(values, "teleport.back-on-death", defaults.teleport.backOnDeath()),
                        flag(values, "teleport.safe-landing", defaults.teleport.safeLanding()),
                        number(values, "teleport.safe-landing-radius", defaults.teleport.safeLandingRadius())),
                new Homes(number(values, "homes.default-limit", defaults.homes.defaultLimit()), limits,
                        flag(values, "homes.bed-or-spawn-fallback", defaults.homes.bedOrSpawnFallback())),
                flag(values, "warps.per-warp-permissions", defaults.perWarpPermissions),
                number(values, "near-radius", defaults.nearRadius),
                number(values, "max-walk-speed", defaults.maxWalkSpeed),
                number(values, "max-fly-speed", defaults.maxFlySpeed),
                number(values, "max-item-amount", defaults.maxItemAmount),
                list(values.getProperty("item-blacklist", "")),
                flag(values, "repair-enchanted", defaults.repairEnchanted),
                text(values, "motd", defaults.motd), text(values, "rules", defaults.rules),
                flag(values, "motd-on-join", defaults.motdOnJoin),
                new Mail(number(values, "mail.max-messages", defaults.mail.maxMessages()),
                        number(values, "mail.max-per-sender", defaults.mail.maxPerSender()),
                        number(values, "mail.expiry-days", defaults.mail.expiryDays()),
                        number(values, "mail.send-cooldown-seconds", defaults.mail.sendCooldownSeconds())),
                number(values, "playtime-top-page-size", defaults.playtimeTopPageSize),
                number(values, "group-invite-minutes", defaults.groupInviteMinutes),
                number(values, "group-home-limit", defaults.groupHomeLimit),
                list(values.getProperty("preferences-off", "")),
                parseTimezone(values.getProperty("timezone", defaults.timezone.getId())),
                number(values, "afk-seconds", defaults.afkSeconds),
                number(values, "combat-log-seconds", defaults.combatLogSeconds),
                list(values.getProperty("sit-blocks", String.join(",", defaults.sitBlocks))), DialogSettings.read(values));
    }

    private static String seatId(String block) {
        String id = block == null ? "" : block.strip().toLowerCase(Locale.ROOT);
        if (id.equals("stairs") || id.equals("slabs") || id.equals("carpets")) return id;
        if (!id.contains(":")) id = "minecraft:" + id;
        if (!RESOURCE_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("sit-blocks entry " + block + " must be stairs, slabs, carpets or a block ID");
        }
        return id;
    }

    /** Only click-to-sit uses the allowlist. The command uses the player's current footing. */
    public boolean canSitOn(String block, boolean stairs, boolean slab) {
        return sitBlocks.contains(block) || stairs && sitBlocks.contains("stairs") || slab && sitBlocks.contains("slabs")
                || block.endsWith("_carpet") && sitBlocks.contains("carpets");
    }

    private static String itemId(String item) {
        String id = item == null ? "" : item.strip().toLowerCase(Locale.ROOT);
        id = id.contains(":") ? id : "minecraft:" + id;
        if (!RESOURCE_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("item-blacklist entry " + item + " is not an item ID");
        }
        return id;
    }

    private static List<String> lines(String name, List<String> lines) {
        if (lines.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException(name + " lines cannot be empty values; use '' for a blank line");
        }
        return List.copyOf(lines);
    }

    public static ZoneId parseTimezone(String value) {
        try {
            return ZoneId.of(value == null ? "" : value.strip());
        } catch (DateTimeException invalid) {
            throw new IllegalArgumentException("timezone must be a valid zone ID, such as UTC or Asia/Singapore", invalid);
        }
    }

    private static void range(String name, int value, int minimum, int maximum) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(name + " must be between " + minimum + " and " + maximum);
        }
    }

    static int number(Properties values, String key, int fallback) {
        String value = values.getProperty(key);
        try {
            return value == null ? fallback : Integer.parseInt(value.strip());
        } catch (NumberFormatException malformed) {
            throw new IllegalArgumentException(key + " must be a whole number");
        }
    }

    static boolean flag(Properties values, String key, boolean fallback) {
        String value = values.getProperty(key);
        if (value == null) {
            return fallback;
        }
        return switch (value.strip().toLowerCase(Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException(key + " must be true or false");
        };
    }

    private static Set<String> list(String value) {
        return Arrays.stream(value.split(",")).map(String::strip).filter(name -> !name.isEmpty())
                .collect(Collectors.toSet());
    }

    private static List<String> text(Properties values, String key, List<String> fallback) {
        String value = values.getProperty(key);
        return value == null ? fallback : value.isEmpty() ? List.of() : List.of(value.split("\n", -1));
    }
}
