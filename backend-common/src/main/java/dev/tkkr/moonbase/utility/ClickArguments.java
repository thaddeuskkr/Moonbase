package dev.tkkr.moonbase.utility;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills placeholders inside the quoted argument of a {@code <click>} tag, which MiniMessage keeps as literal text.
 * A template such as {@code <click:run_command:'/tpaccept <player>'>} then runs the command for that player.
 * Values are escaped for the quote, so they stay inside the argument and are never parsed as formatting.
 */
public final class ClickArguments {
    private static final Pattern CLICK = Pattern.compile(
            "<click:([a-zA-Z_]+):(?:'((?:[^'\\\\]|\\\\.)*)'|\"((?:[^\"\\\\]|\\\\.)*)\")>");
    private static final Pattern PLACEHOLDER = Pattern.compile("<([a-zA-Z0-9_-]+)>");

    private ClickArguments() {
    }

    /** Builds the clickable command used by the bundled templates: {@code run} runs and {@code label} is shown. */
    public static String run(String run, String label, String color) {
        String argument = run.contains(" ") || run.contains("<") ? '"' + run + '"' : run;
        return "<click:run_command:" + argument + "><hover:show_text:\"Click to run " + label + "\"><" + color + ">"
                + label + "</" + color + "></hover></click>";
    }

    public static String run(String run, String color) {
        return run(run, run, color);
    }

    /**
     * Builds a command that a click places in the chat box without sending, for commands that still need arguments.
     * {@code color} may be {@code null} to keep the surrounding color.
     */
    public static String suggest(String suggestion, String label, String color) {
        String text = color == null ? label : "<" + color + ">" + label + "</" + color + ">";
        return "<click:suggest_command:\"" + suggestion + "\"><hover:show_text:\"Click to fill in "
                + suggestion.strip() + "\">" + text + "</hover></click>";
    }

    public static String suggest(String suggestion, String label) {
        return suggest(suggestion, label, null);
    }

    /** The part of a usage line before its first argument, such as {@code "/group create "} for a group usage line. */
    public static String suggestion(String usage) {
        StringBuilder output = new StringBuilder();
        for (String word : usage.strip().split(" +")) {
            if (!output.isEmpty() && (word.startsWith("<") || word.startsWith("[") || word.startsWith("(")
                    || word.contains("|"))) {
                return output.append(' ').toString();
            }
            output.append(output.isEmpty() ? "" : " ").append(word);
        }
        return output.toString();
    }

    /** Style a label without changing the command that uses the same placeholder. */
    static String styleLabel(String template, String placeholder, String styled) {
        if (placeholder.equals(styled)) return template;
        Matcher click = CLICK.matcher(template);
        StringBuilder result = new StringBuilder();
        int start = 0;
        while (click.find()) {
            result.append(template.substring(start, click.start()).replace(placeholder, styled));
            result.append(click.group());
            start = click.end();
        }
        return result.append(template.substring(start).replace(placeholder, styled)).toString();
    }

    public static String inline(String template, Map<String, String> values) {
        if (values.isEmpty() || !template.contains("<click:")) {
            return template;
        }
        Matcher click = CLICK.matcher(template);
        StringBuilder output = new StringBuilder();
        while (click.find()) {
            char quote = click.group(2) != null ? '\'' : '"';
            String argument = click.group(2) != null ? click.group(2) : click.group(3);
            Matcher placeholder = PLACEHOLDER.matcher(argument);
            StringBuilder filled = new StringBuilder();
            while (placeholder.find()) {
                String value = values.get(placeholder.group(1));
                placeholder.appendReplacement(filled, Matcher.quoteReplacement(
                        value == null ? placeholder.group() : escape(value, quote)));
            }
            placeholder.appendTail(filled);
            click.appendReplacement(output, Matcher.quoteReplacement(
                    "<click:" + click.group(1) + ":" + quote + filled + quote + ">"));
        }
        return click.appendTail(output).toString();
    }

    /** Removes the quotes and escapes from a quoted tag argument. Unquoted arguments are returned unchanged. */
    public static String unquote(String argument) {
        if (argument.length() < 2) {
            return argument;
        }
        char quote = argument.charAt(0);
        if ((quote != '\'' && quote != '"') || argument.charAt(argument.length() - 1) != quote) {
            return argument;
        }
        StringBuilder output = new StringBuilder(argument.length());
        for (int index = 1; index < argument.length() - 1; index++) {
            char next = argument.charAt(index);
            if (next == '\\' && index + 1 < argument.length() - 1) {
                next = argument.charAt(++index);
            }
            output.append(next);
        }
        return output.toString();
    }

    private static String escape(String value, char quote) {
        StringBuilder output = new StringBuilder(value.length());
        for (char next : value.toCharArray()) {
            if (next == '\\' || next == quote) {
                output.append('\\');
            }
            output.append(next);
        }
        return output.toString();
    }
}
