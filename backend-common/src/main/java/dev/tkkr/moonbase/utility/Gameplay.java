package dev.tkkr.moonbase.utility;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Player-local visuals, thresholds and interactions. The server's world and idle policy remain authoritative. */
public record Gameplay(boolean coordinates, int warnAt, Time time, Weather weather, Combat combat,
                       Set<String> extras) {
    private static final List<String> EXTRA_KEYS = List.of("direction", "biome", "clock", "refill", "sitting");

    public Gameplay {
        extras = Set.copyOf(extras);
    }

    public Gameplay(boolean coordinates, int warnAt, Time time, Weather weather, Combat combat) {
        this(coordinates, warnAt, time, weather, combat, Set.of());
    }

    boolean hasHud() {
        return coordinates || extras.contains("direction") || extras.contains("biome") || extras.contains("clock");
    }

    public static final String COMBAT_BYPASS = "moonbase.bypass.combat_log";
    /** Only the authority can grant EXEMPT. A player's own preference selects SHOW or HIDE. */
    public enum Combat { SHOW, HIDE, EXEMPT }

    public static final Gameplay DEFAULT = new Gameplay(false, 0, Time.SERVER, Weather.SERVER, Combat.SHOW);
    public static final List<String> PERMISSIONS = Stream.concat(
            Stream.of("durability", "personaltime", "personalweather"), EXTRA_KEYS.stream()).toList();
    public static final int DEFAULT_WARNING = 10;

    public record Gear(String slot, String item, String name, int remaining, int max) {}

    public enum Time {
        SERVER(-1), DAWN(0), NOON(6000), SUNSET(12000), MIDNIGHT(18000);
        public final int ticks;
        Time(int ticks) { this.ticks = ticks; }
    }

    public enum Weather { SERVER, CLEAR, RAIN }

    public static String permission(String key) {
        return "moonbase.settings." + key;
    }

    public static Gameplay read(Map<String, Boolean> preferences, Predicate<String> allowed, boolean combatBypass) {
        boolean hud = preferences.getOrDefault("coordinates", false) && allowed.test("coordinates");
        boolean warn = preferences.getOrDefault("durability", false) && allowed.test("durability");
        int time = value(preferences, "personaltime", Time.values().length - 1);
        int weather = value(preferences, "personalweather", Weather.values().length - 1);
        Combat timer = preferences.getOrDefault("combattimer", true) ? Combat.SHOW : Combat.HIDE;
        return new Gameplay(hud, warn ? warning(preferences) : 0,
                time > 0 && allowed.test("personaltime") ? Time.values()[time] : Time.SERVER,
                weather > 0 && allowed.test("personalweather") ? Weather.values()[weather] : Weather.SERVER,
                combatBypass ? Combat.EXEMPT : timer, EXTRA_KEYS.stream()
                .filter(key -> preferences.getOrDefault(key, false) && allowed.test(key))
                .collect(Collectors.toUnmodifiableSet()));
    }

    public static int afkSeconds(Map<String, Boolean> preferences, int serverSeconds) {
        if (serverSeconds == 0 || !preferences.getOrDefault("autoafk", true)) return 0;
        int minutes = value(preferences, "timeout", 60);
        return minutes == 0 ? serverSeconds : minutes * 60;
    }

    static int warning(Map<String, Boolean> preferences) {
        int percent = value(preferences, "threshold", 50);
        return percent == 0 ? DEFAULT_WARNING : percent;
    }

    // Store a bounded number in one atomic update to the existing boolean preference store.
    static Map<String, Boolean> flags(String key, int value, int max) {
        if (value < 0 || value > max) throw new IllegalArgumentException("Invalid gameplay value");
        var flags = new HashMap<String, Boolean>();
        for (int bit = 1; bit <= max; bit <<= 1) flags.put(key + "-" + bit, (value & bit) != 0);
        return Map.copyOf(flags);
    }

    static int value(Map<String, Boolean> preferences, String key, int max) {
        int result = 0;
        for (int bit = 1; bit <= max; bit <<= 1) {
            if (preferences.getOrDefault(key + "-" + bit, false)) result |= bit;
        }
        return result <= max ? result : 0;
    }

    /** Optional suffix to PREFERENCES. An absent suffix resets any earlier override. */
    public String suffix() {
        if (equals(DEFAULT)) return "";
        var flags = new StringBuilder();
        if (!extras.isEmpty()) {
            flags.append(':');
            for (String key : EXTRA_KEYS) flags.append(extras.contains(key) ? '1' : '0');
        }
        return ":" + (coordinates ? "1" : "0") + ":" + warnAt + ":" + time.name() + ":" + weather.name()
                + (combat == Combat.SHOW && extras.isEmpty() ? "" : ":" + combat.name()) + flags;
    }

    static Gameplay decode(String[] parts) {
        if (parts.length == 1) return DEFAULT;
        if (parts.length < 5 || parts.length > 7 || !parts[1].matches("[01]") || !parts[2].matches("[0-9]{1,2}")) return null;
        var extras = new HashSet<String>();
        if (parts.length == 7) {
            if (!parts[6].matches("[01]{5}")) return null;
            for (int i = 0; i < EXTRA_KEYS.size(); i++) {
                if (parts[6].charAt(i) == '1') extras.add(EXTRA_KEYS.get(i));
            }
        }
        int threshold = Integer.parseInt(parts[2]);
        if (threshold > 50) return null;
        try {
            return new Gameplay(parts[1].equals("1"), threshold, Time.valueOf(parts[3]), Weather.valueOf(parts[4]),
                    parts.length >= 6 ? Combat.valueOf(parts[5]) : Combat.SHOW, extras);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
