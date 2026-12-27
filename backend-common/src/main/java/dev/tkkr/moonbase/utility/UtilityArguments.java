package dev.tkkr.moonbase.utility;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

public final class UtilityArguments {
    private UtilityArguments() {
    }

    public static String standardWorldId(String input) {
        return switch (input.toLowerCase(Locale.ROOT)) {
            case "world", "overworld", "normal" -> "minecraft:overworld";
            case "world_nether", "nether", "the_nether" -> "minecraft:the_nether";
            case "world_the_end", "end", "the_end" -> "minecraft:the_end";
            default -> input;
        };
    }

    public static UtilityCommands.Position nearestLanding(int currentY, int minimum, int maximum,
            java.util.function.IntFunction<UtilityCommands.Position> atHeight) {
        if (minimum > maximum) {
            return null;
        }
        int center = Math.clamp(currentY, minimum, maximum);
        for (int distance = 0; distance <= Math.max(center - minimum, maximum - center); distance++) {
            if (center + distance <= maximum) {
                var candidate = atHeight.apply(center + distance);
                if (candidate != null) {
                    return candidate;
                }
            }
            if (distance != 0 && center - distance >= minimum) {
                var candidate = atHeight.apply(center - distance);
                if (candidate != null) {
                    return candidate;
                }
            }
        }
        return null;
    }

    /** Returns the safe destination with its feet in block ({@code x}, {@code y}, {@code z}), or null. */
    @FunctionalInterface
    public interface Spot {
        UtilityCommands.Position at(int x, int y, int z);
    }

    private record Column(int x, int z, int distanceSquared) {}

    // The configured radius is 0–16. Reuse the sorted offsets across players and warmup checks.
    private static final ConcurrentHashMap<Integer, List<Column>> COLUMNS = new ConcurrentHashMap<>();

    private static List<Column> columns(int radius) {
        var columns = new ArrayList<Column>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                columns.add(new Column(dx, dz, dx * dx + dz * dz));
            }
        }
        columns.sort(Comparator.comparingInt(Column::distanceSquared));
        return List.copyOf(columns);
    }

    /**
     * Finds the safe spot nearest block ({@code x}, {@code y}, {@code z}): checks every column within {@code radius}
     * blocks horizontally, nearest first, at heights within {@code height} blocks of {@code y} and between
     * {@code minimum} and {@code maximum}, and returns the closest spot found, or null.
     */
    public static UtilityCommands.Position nearestSafe(int x, int y, int z, int radius, int height, int minimum,
                                                      int maximum, Spot spot) {
        int bottom = Math.max(minimum, y - height);
        int top = Math.min(maximum, y + height);
        if (bottom > top) {
            return null;
        }
        UtilityCommands.Position best = null;
        long bestDistance = Long.MAX_VALUE;
        for (Column column : COLUMNS.computeIfAbsent(radius, UtilityArguments::columns)) {
            if (column.distanceSquared() >= bestDistance) break;
            // A tie keeps the earlier column. Skip block checks too far above or below to improve it.
            int reach = best == null ? height : (int) Math.sqrt(bestDistance - column.distanceSquared() - 1);
            var candidate = nearestLanding(y, Math.max(bottom, y - reach), Math.min(top, y + reach),
                    candidateY -> spot.at(x + column.x(), candidateY, z + column.z()));
            if (candidate != null) {
                long dy = (long) Math.floor(candidate.y()) - y;
                bestDistance = column.distanceSquared() + dy * dy;
                best = candidate;
            }
        }
        return best;
    }

    /** Both authorities accept [player] [on|off]. A missing value toggles the current setting. */
    public record TeleportToggle(String player, Boolean value) {
        public static TeleportToggle parse(String[] args) {
            if (args.length == 0) return new TeleportToggle(null, null);
            Boolean first = toggle(args[0]);
            if (args.length == 1) return first == null ? new TeleportToggle(args[0], null)
                    : new TeleportToggle(null, first);
            if (args.length != 2 || first != null) return null;
            Boolean value = toggle(args[1]);
            return value == null ? null : new TeleportToggle(args[0], value);
        }
    }

    static Boolean toggle(String value) {
        return value.equalsIgnoreCase("on") ? Boolean.TRUE : value.equalsIgnoreCase("off") ? Boolean.FALSE : null;
    }

    /** Keep the requested amount intact so InventoryCommands can reject it before handing out any items. */
    public static int itemCount(String[] args) {
        if (args.length == 1) {
            return 1;
        }
        if (args.length == 2) {
            try {
                return Math.max(0, Integer.parseInt(args[1]));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    public static String mode(String[] args) {
        if (args.length != 1) {
            return "";
        }
        return switch (args[0].toLowerCase(Locale.ROOT)) {
            case "0", "s", "survival" -> "survival";
            case "1", "c", "creative" -> "creative";
            case "2", "a", "adventure" -> "adventure";
            case "3", "sp", "spectator" -> "spectator";
            default -> "";
        };
    }

    public static int boundedInt(String input, int min, int max) {
        try {
            int value = Integer.parseInt(input);
            return value >= min && value <= max ? value : -1;
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    public static <T> List<T> lore(List<T> existing, String[] args,
                                            java.util.function.Function<String, T> text) {
        if (args.length == 0) {
            return null;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "clear" -> {
                return args.length == 1 ? List.of() : null;
            }
            case "add" -> {
                if (args.length < 2 || existing.size() >= 32) {
                    return null;
                }
                var updated = new ArrayList<>(existing);
                updated.add(text.apply(String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length))));
                return updated;
            }
            case "set" -> {
                int line = args.length < 3 ? -1 : boundedInt(args[1], 1, existing.size());
                if (line < 1) {
                    return null;
                }
                var updated = new ArrayList<>(existing);
                updated.set(line - 1, text.apply(String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length))));
                return updated;
            }
            default -> {
                return null;
            }
        }
    }

    public static long time(String command, String[] args) {
        if (args.length == 0) {
            return switch (command) {
                case "day" -> 1000;
                case "night" -> 13000;
                default -> -1;
            };
        }
        if (!command.equals("time") || args.length > 2 || (args.length == 2 && !args[0].equalsIgnoreCase("set"))) {
            return -1;
        }
        String value = args[args.length - 1].toLowerCase(Locale.ROOT);
        return switch (value) {
            case "day", "sunrise" -> 1000;
            case "noon" -> 6000;
            case "night", "sunset" -> 13000;
            case "midnight" -> 18000;
            default -> {
                try {
                    yield Math.max(-1, Long.parseLong(value));
                } catch (NumberFormatException ignored) {
                    yield -1;
                }
            }
        };
    }

    public record Weather(boolean rain, boolean thunder, int ticks) {
        public static Weather parse(String[] args) {
            if (args.length < 1 || args.length > 2) {
                return null;
            }
            int ticks = 6000;
            if (args.length == 2) {
                try {
                    int seconds = Integer.parseInt(args[1]);
                    if (seconds < 1 || seconds > 1_000_000) {
                        return null;
                    }
                    ticks = seconds * 20;
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            return switch (args[0].toLowerCase(Locale.ROOT)) {
                case "clear", "sun", "sunny" -> new Weather(false, false, ticks);
                case "storm", "rain" -> new Weather(true, false, ticks);
                case "thunder" -> new Weather(true, true, ticks);
                default -> null;
            };
        }
    }
}
