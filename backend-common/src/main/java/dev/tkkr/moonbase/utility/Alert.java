package dev.tkkr.moonbase.utility;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** One active notice per authority. Only the bar ticks. Chat and Discord receive a single announcement. */
public record Alert(boolean countdown, int seconds, String colour, String outputs, String message) {
    public static final List<String> COLOURS = List.of("blue", "green", "pink", "purple", "red", "white", "yellow");
    public static final List<String> OUTPUTS = List.of("bar", "chat", "discord", "bar,chat", "bar,discord", "chat,discord", "all");
    public static final String USAGE = "<yellow>Use /alert show|countdown (seconds) (colour) (outputs) (message) or /alert stop.</yellow>";
    public static final Alert STOP = new Alert(false, 0, "white", "bar", "");

    public static Alert parse(String[] args, boolean linked) {
        if (args.length == 1 && args[0].equalsIgnoreCase("stop")) return STOP;
        if (args.length < 5) return null;
        boolean countdown = args[0].equalsIgnoreCase("countdown");
        if (!countdown && !args[0].equalsIgnoreCase("show")) return null;
        int seconds;
        try {
            seconds = Integer.parseInt(args[1]);
        } catch (NumberFormatException invalid) {
            return null;
        }
        String colour = args[2].toLowerCase(Locale.ROOT);
        String outputs = args[3].toLowerCase(Locale.ROOT);
        String message = String.join(" ", Arrays.copyOfRange(args, 4, args.length)).strip();
        if (seconds < (countdown ? 1 : 0) || seconds > 86400 || !COLOURS.contains(colour)
                || !OUTPUTS.contains(outputs) || !linked && outputs.contains("discord")
                || !DialogActions.messageValid(message)) return null;
        return new Alert(countdown, seconds, colour, outputs, message);
    }

    public boolean sends(String output) {
        return !message.isEmpty() && (outputs.equals("all") || outputs.contains(output));
    }

    public String title(long left) {
        if (!countdown) return message;
        var time = left / 60 + ":" + (left % 60 < 10 ? "0" : "") + left % 60;
        return message + " · " + time;
    }

    public String encode() {
        return message.isEmpty() ? "stop" : (countdown ? "countdown " : "show ") + seconds + " " + colour + " " + outputs + " " + message;
    }

    public record Frame(String title, String colour, float progress) {}

    public Frame frame(long elapsedMillis) {
        long left = seconds * 1000L - Math.max(0, elapsedMillis);
        if (!sends("bar") || seconds > 0 && left <= 0) return null;
        return new Frame(title(Math.ceilDiv(left, 1000L)), colour, countdown ? left / (seconds * 1000f) : 1f);
    }
}
