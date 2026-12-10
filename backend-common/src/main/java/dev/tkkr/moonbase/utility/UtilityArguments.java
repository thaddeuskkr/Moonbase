package dev.tkkr.moonbase.utility;

import java.util.Locale;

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

    public static int itemCount(String[] args) {
        if (args.length == 1) {
            return 1;
        }
        if (args.length == 2) {
            try {
                return Math.clamp(Integer.parseInt(args[1]), 0, 2304);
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

    /** Formats a speed on the 0–10 command scale with at most one decimal place. */
    public static String speed(double scaled) {
        double rounded = Math.round(scaled * 10) / 10.0;
        return rounded == Math.rint(rounded) ? Long.toString((long) rounded) : Double.toString(rounded);
    }

    public static int boundedInt(String input, int min, int max) {
        try {
            int value = Integer.parseInt(input);
            return value >= min && value <= max ? value : -1;
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    public static <T> java.util.List<T> lore(java.util.List<T> existing, String[] args,
                                            java.util.function.Function<String, T> text) {
        if (args.length == 0) {
            return null;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "clear" -> {
                return args.length == 1 ? java.util.List.of() : null;
            }
            case "add" -> {
                if (args.length < 2 || existing.size() >= 32) {
                    return null;
                }
                var updated = new java.util.ArrayList<>(existing);
                updated.add(text.apply(String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length))));
                return updated;
            }
            case "set" -> {
                int line = args.length < 3 ? -1 : boundedInt(args[1], 1, existing.size());
                if (line < 1) {
                    return null;
                }
                var updated = new java.util.ArrayList<>(existing);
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
