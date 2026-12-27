package dev.tkkr.moonbase.utility;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** A notice or cancellation. Only the bar ticks. Chat and Discord receive a single announcement. */
public record Alert(boolean countdown, int seconds, String colour, String outputs, String message,
                    List<String> servers, String stopId) {
    public static final List<String> COLOURS = List.of("blue", "green", "pink", "purple", "red", "white", "yellow");
    public static final List<String> OUTPUTS = List.of("bar", "chat", "discord", "bar,chat", "bar,discord", "chat,discord", "all");
    public static final String USAGE = "<yellow>Use /alert <scope>show|countdown (duration, e.g. 3m10s) (colour) (outputs) (message), /alert list or /alert stop [id|all].</yellow>";
    public static final Alert STOP = stop("all");
    private static final Pattern DURATION = Pattern.compile("(?:(\\d+)m)?(?:(\\d+)s)?", Pattern.CASE_INSENSITIVE);

    public Alert {
        servers = List.copyOf(servers);
    }

    /** Every proxy sees the same message UUID, including when several alerts start in the same millisecond. */
    public static String id(UUID messageId) {
        return messageId.toString().substring(24);
    }

    private static Alert stop(String id) {
        return new Alert(false, 0, "white", "bar", "", List.of(), id);
    }

    public static Alert parse(String[] args, boolean linked) {
        if (args.length == 0) return null;
        if (args[0].equalsIgnoreCase("stop")) {
            if (args.length == 1 || args.length == 2 && args[1].equalsIgnoreCase("all")) return STOP;
            return args.length == 2 && args[1].matches("[a-fA-F0-9]{12}") ? stop(args[1].toLowerCase(Locale.ROOT)) : null;
        }
        int start = args[0].equalsIgnoreCase("server") ? 2 : 0;
        if (args.length < start + 5) return null;
        List<String> servers = List.of();
        if (start != 0) {
            if (!linked) return null;
            servers = Arrays.stream(args[1].split(",", -1)).map(name -> name.toLowerCase(Locale.ROOT)).distinct().toList();
            if (servers.stream().anyMatch(String::isBlank)) return null;
        }
        boolean countdown = args[start].equalsIgnoreCase("countdown");
        if (!countdown && !args[start].equalsIgnoreCase("show")) return null;
        int seconds = duration(args[start + 1]);
        String colour = args[start + 2].toLowerCase(Locale.ROOT);
        String outputs = args[start + 3].toLowerCase(Locale.ROOT);
        String message = String.join(" ", Arrays.copyOfRange(args, start + 4, args.length)).strip();
        if (!validOptions(countdown, seconds, colour, outputs, linked) || !DialogActions.messageValid(message)) return null;
        return new Alert(countdown, seconds, colour, outputs, message, servers, null);
    }

    static boolean validOptions(boolean countdown, int seconds, String colour, String outputs, boolean linked) {
        return seconds >= (countdown ? 1 : 0) && seconds <= 86400 && COLOURS.contains(colour)
                && OUTPUTS.contains(outputs) && (linked || !outputs.contains("discord"));
    }

    static int duration(String value) {
        try {
            if (value.matches("[0-9]+")) return Integer.parseInt(value);
            var parts = DURATION.matcher(value);
            if (value.isEmpty() || !parts.matches()) return -1;
            int minutes = parts.group(1) == null ? 0 : Integer.parseInt(parts.group(1));
            int seconds = parts.group(2) == null ? 0 : Integer.parseInt(parts.group(2));
            return Math.addExact(Math.multiplyExact(minutes, 60), seconds);
        } catch (NumberFormatException | ArithmeticException invalid) {
            return -1;
        }
    }

    public boolean reaches(String server) {
        return servers.isEmpty() || server != null && servers.contains(server.toLowerCase(Locale.ROOT));
    }

    public boolean sends(String output) {
        return stopId == null && (outputs.equals("all") || outputs.contains(output));
    }

    public String title(long left) {
        if (!countdown) return message;
        var time = left / 60 + ":" + (left % 60 < 10 ? "0" : "") + left % 60;
        return message + " · " + time;
    }

    public String encode() {
        if (stopId != null) return stopId.equals("all") ? "stop" : "stop " + stopId;
        // Older proxies reject the server prefix instead of treating a targeted alert as global.
        String scope = servers.isEmpty() ? "" : "server " + String.join(",", servers) + " ";
        return scope + (countdown ? "countdown " : "show ") + seconds + " " + colour + " " + outputs + " " + message;
    }

    public static Alert decode(String content) {
        return parse(content.split(" ", content.startsWith("server ") ? 7 : 5), true);
    }

    public record Frame(String title, String colour, float progress) {}

    public Frame frame(long elapsedMillis) {
        long left = seconds * 1000L - Math.max(0, elapsedMillis);
        if (!sends("bar") || seconds > 0 && left <= 0) return null;
        return new Frame(title(Math.ceilDiv(left, 1000L)), colour, countdown ? left / (seconds * 1000f) : 1f);
    }
}
