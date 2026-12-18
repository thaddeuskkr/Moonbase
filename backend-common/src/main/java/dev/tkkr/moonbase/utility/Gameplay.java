package dev.tkkr.moonbase.utility;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Player-local visuals and thresholds. The server's world and idle policy remain authoritative. */
public record Gameplay(boolean coordinates, int warnAt, Time time, Weather weather, Combat combat) {
    public static final String COMBAT_BYPASS = "moonbase.bypass.combat_log";
    /** Only the authority can grant EXEMPT. A player's own preference selects SHOW or HIDE. */
    public enum Combat { SHOW, HIDE, EXEMPT }

    public static final Gameplay DEFAULT = new Gameplay(false, 0, Time.SERVER, Weather.SERVER, Combat.SHOW);
    public static final List<String> PERMISSIONS = List.of("durability", "personaltime", "personalweather");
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
                combatBypass ? Combat.EXEMPT : timer);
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
        return ":" + (coordinates ? "1" : "0") + ":" + warnAt + ":" + time.name() + ":" + weather.name()
                + (combat == Combat.SHOW ? "" : ":" + combat.name());
    }

    static Gameplay decode(String[] parts) {
        if (parts.length == 1) return DEFAULT;
        if ((parts.length != 5 && parts.length != 6) || !parts[1].matches("[01]") || !parts[2].matches("[0-9]{1,2}")) return null;
        int threshold = Integer.parseInt(parts[2]);
        if (threshold > 50) return null;
        try {
            return new Gameplay(parts[1].equals("1"), threshold, Time.valueOf(parts[3]), Weather.valueOf(parts[4]),
                    parts.length == 6 ? Combat.valueOf(parts[5]) : Combat.SHOW);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
