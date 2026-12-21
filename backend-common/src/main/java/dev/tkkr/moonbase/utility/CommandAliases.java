package dev.tkkr.moonbase.utility;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.ArgumentBuilder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Operator-defined commands that run another command as the player who uses them, such as {@code /devmail <message...>}
 * running {@code /mail send tkkr <message>}. Velocity owns them on a linked network; a standalone backend reads them
 * from its {@code config.yml}.
 *
 * <p>An alias's {@code usage} declares its arguments: {@code <name>} is a required word, {@code [name]} an optional word,
 * {@code [name=value]} an optional word with a default, and a trailing {@code ...}, as in {@code <message...>}, reads
 * the rest of the line. Optional arguments follow required ones, and only the last argument may read the rest of the
 * line. {@code run} names each argument as {@code <name>}; anything else in angle brackets, such as MiniMessage tags,
 * stays as written. Without a usage, whatever the player types after the alias is added to the end of {@code run}.
 * Values are inserted once and never parsed again, so a player cannot type a placeholder.
 */
public final class CommandAliases {
    public static final CommandAliases NONE = new CommandAliases(List.of(), Set.of());
    /** The {@code backend} message for an alias used without its required arguments or with extra words. */
    public static final String USAGE_KEY = "alias-usage";
    public static final String USAGE_FALLBACK = "<red>Usage: " + ClickArguments.suggest("<suggestion>", "<usage>")
            + "</red>";
    /** The {@code backend} message for an expanded command too long for the player to send. */
    public static final String TOO_LONG_KEY = "alias-too-long";
    public static final String TOO_LONG_FALLBACK = "<red>That command is too long to run.</red>";
    /** The longest command, without its slash, that a client may send. */
    public static final int MAX_COMMAND_LENGTH = 255;
    /** Moonbase's own command names, which an alias cannot replace. */
    public static final Set<String> RESERVED = Stream.of(UtilityCommands.COMMANDS.stream(),
                    ChatCommandNames.COMMANDS.stream(), ChatCommandNames.PROXY_COMMANDS.stream(),
                    Stream.of("moonbase"))
            .flatMap(names -> names).collect(Collectors.toUnmodifiableSet());

    private static final String PREFIX = "command-alias.";
    private static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern ARGUMENT = Pattern.compile(
            "<([a-zA-Z0-9_-]+)(\\.\\.\\.)?>|\\[([a-zA-Z0-9_-]+)(\\.\\.\\.)?(?:=(\\S+?))?]");
    private static final Pattern PLACEHOLDER = Pattern.compile("( ?)<([a-zA-Z0-9_-]+)>");

    /** One declared argument. {@code fallback} is the value of a missing optional argument. */
    public record Parameter(String name, boolean required, boolean rest, String fallback) {
        /** The argument as players see it in usage lines and command hints, such as {@code [home=main]}. */
        public String display() {
            String body = name + (rest ? "..." : "") + (fallback.isEmpty() ? "" : "=" + fallback);
            return required ? "<" + body + ">" : "[" + body + "]";
        }
    }

    /**
     * One alias. {@code parameters} is null when the alias has no usage and passes whatever follows it to the end of
     * {@code run}. {@code run} has no leading slash. {@code permission}, when not null, is needed to see and use it.
     */
    public record Alias(String name, List<Parameter> parameters, String run, String permission) {
        public Alias {
            parameters = parameters == null ? null : List.copyOf(parameters);
        }

        /** The usage line, such as {@code /devmail <message...>}. */
        public String usage() {
            if (parameters == null) {
                return "/" + name + " [arguments...]";
            }
            return Stream.concat(Stream.of("/" + name), parameters.stream().map(Parameter::display))
                    .collect(Collectors.joining(" "));
        }

        /**
         * Returns the command to run, without a slash, for {@code typed}, the text after the alias. Returns nothing
         * when a required argument is missing or there are more words than arguments.
         */
        public Optional<String> expand(String typed) {
            String input = typed == null ? "" : typed.strip();
            if (parameters == null) {
                return Optional.of(input.isEmpty() ? run : run + " " + input);
            }
            Map<String, String> values = new LinkedHashMap<>();
            int cursor = 0;
            for (Parameter parameter : parameters) {
                cursor = skipSpaces(input, cursor);
                String value;
                if (parameter.rest()) {
                    value = input.substring(cursor);
                    cursor = input.length();
                } else {
                    int end = cursor;
                    while (end < input.length() && !Character.isWhitespace(input.charAt(end))) {
                        end++;
                    }
                    value = input.substring(cursor, end);
                    cursor = end;
                }
                if (value.isEmpty()) {
                    if (parameter.required()) {
                        return Optional.empty();
                    }
                    value = parameter.fallback();
                }
                values.put(parameter.name(), value);
            }
            if (skipSpaces(input, cursor) < input.length()) {
                return Optional.empty();
            }
            Matcher matcher = PLACEHOLDER.matcher(run);
            StringBuilder output = new StringBuilder();
            while (matcher.find()) {
                String value = values.get(matcher.group(2));
                String replacement = value == null ? matcher.group()
                        : value.isEmpty() ? "" : matcher.group(1) + value;
                matcher.appendReplacement(output, Matcher.quoteReplacement(replacement));
            }
            matcher.appendTail(output);
            return Optional.of(output.toString().strip());
        }

        private static int skipSpaces(String input, int cursor) {
            while (cursor < input.length() && Character.isWhitespace(input.charAt(cursor))) {
                cursor++;
            }
            return cursor;
        }
    }

    private final Map<String, Alias> aliases;

    /**
     * Checks {@code aliases} together: names must be unique, outside {@code reserved} and Moonbase's own commands, and
     * no alias may run another alias.
     */
    public CommandAliases(Collection<Alias> aliases, Set<String> reserved) {
        Map<String, Alias> byName = new TreeMap<>();
        for (Alias alias : aliases) {
            if (RESERVED.contains(alias.name()) || reserved.contains(alias.name())) {
                throw new IllegalArgumentException("command-aliases." + alias.name()
                        + " is the name of a Moonbase command or channel; choose another name");
            }
            if (byName.put(alias.name(), alias) != null) {
                throw new IllegalArgumentException("command-aliases." + alias.name() + " is defined twice");
            }
        }
        for (Alias alias : byName.values()) {
            String target = root(alias.run());
            if (byName.containsKey(target)) {
                throw new IllegalArgumentException("command-aliases." + alias.name() + " runs /" + target
                        + ", which is also an alias. Aliases cannot run other aliases");
            }
        }
        this.aliases = Map.copyOf(byName);
    }

    /** Builds and checks one alias. {@code usage} and {@code permission} may be null or blank. */
    public static Alias alias(String name, String usage, String run, String permission) {
        String where = "command-aliases." + name;
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(where + " needs a name of up to 32 lowercase letters, digits, "
                    + "underscores, or hyphens");
        }
        if (run == null || run.isBlank()) {
            throw new IllegalArgumentException(where + " needs a command to run");
        }
        String command = run.strip();
        command = command.startsWith("/") ? command.substring(1).stripLeading() : command;
        if (command.isEmpty() || command.contains("\n") || command.contains("\r")) {
            throw new IllegalArgumentException(where + " needs a single-line command to run");
        }
        String required = permission == null || permission.isBlank() ? null : permission.strip();
        if (required != null && required.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(where + " permission cannot contain spaces");
        }
        List<Parameter> parameters = usage == null || usage.isBlank() ? null : parameters(where, usage.strip());
        if (parameters != null) {
            Set<String> used = new HashSet<>();
            Matcher placeholders = PLACEHOLDER.matcher(command);
            while (placeholders.find()) {
                used.add(placeholders.group(2));
            }
            for (Parameter parameter : parameters) {
                if (!used.contains(parameter.name())) {
                    throw new IllegalArgumentException(where + " usage declares <" + parameter.name()
                            + ">, which its command never uses");
                }
            }
        }
        return new Alias(name, parameters, command, required);
    }

    private static List<Parameter> parameters(String where, String usage) {
        List<Parameter> parameters = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (String token : usage.split("\\s+")) {
            Matcher matcher = ARGUMENT.matcher(token);
            if (!matcher.matches()) {
                throw new IllegalArgumentException(where + " usage has " + token + ", which is not <name>, [name], "
                        + "[name=default], or one of them with ... for the rest of the line");
            }
            boolean required = matcher.group(1) != null;
            String name = required ? matcher.group(1) : matcher.group(3);
            boolean rest = (required ? matcher.group(2) : matcher.group(4)) != null;
            String fallback = required || matcher.group(5) == null ? "" : matcher.group(5);
            if (!names.add(name)) {
                throw new IllegalArgumentException(where + " usage names <" + name + "> twice");
            }
            if (!parameters.isEmpty() && parameters.getLast().rest()) {
                throw new IllegalArgumentException(where + " usage can only read the rest of the line in its last "
                        + "argument");
            }
            if (required && !parameters.isEmpty() && !parameters.getLast().required()) {
                throw new IllegalArgumentException(where + " usage has required <" + name
                        + "> after an optional argument");
            }
            parameters.add(new Parameter(name, required, rest, fallback));
        }
        return parameters;
    }

    public Optional<Alias> get(String name) {
        return Optional.ofNullable(aliases.get(name.toLowerCase(Locale.ROOT)));
    }

    public Collection<Alias> all() {
        return aliases.values();
    }

    public boolean isEmpty() {
        return aliases.isEmpty();
    }

    /** Keep operator-supplied field labels and the original, unexpanded text for execution. */
    public static <S> void attach(ArgumentBuilder<S, ?> literal, Alias alias, CommandTree.Arguments<S> arguments,
                                  Command<S> executor, java.util.function.BiFunction<S, String, List<String>> players) {
        var slots = alias.parameters() == null ? List.of(CommandSyntax.Slot.of("arguments", CommandSyntax.Kind.TEXT))
                : alias.parameters().stream().map(parameter -> CommandSyntax.Slot.of(
                        parameter.name() + (parameter.rest() ? "..." : ""), CommandSyntax.Kind.VALUE)).toList();
        var template = List.of(alias.run().split("\\s+"));
        String target = root(template.getFirst());
        var chain = CommandTree.chain(slots, 0, arguments, (source, typed, partial) -> {
            List<String> prefix = template.subList(1, template.size());
            if (alias.parameters() == null) {
                prefix = new ArrayList<>(prefix);
                prefix.addAll(typed);
            } else {
                int index = Math.min(typed.size(), slots.size() - 1);
                var parameter = alias.parameters().get(index);
                if (index < typed.size() && !parameter.rest()) return List.of();
                if (parameter.name().equalsIgnoreCase("player")) return players.apply(source, partial);
                int position = prefix.indexOf("<" + parameter.name() + ">");
                if (position < 0) return List.of();
                prefix = prefix.subList(0, position);
            }
            // Only infer public argument types from a fixed Moonbase command. Never suggest a configured
            // default, a password, or the expansion itself.
            if (!RESERVED.contains(target)) return List.of();
            var slot = CommandSyntax.slot(target, prefix);
            if (slot == null) return List.of();
            if (slot.kind() == CommandSyntax.Kind.PLAYER) return players.apply(source, partial);
            return slot.chat() ? ChatTokens.suggestions(partial) : List.of();
        }, (context, ignored) -> executor.run(context));
        if (chain != null) literal.then(chain);
    }

    /**
     * Runs the standalone alias {@code name} for {@code player}, who typed {@code typed} after it: hands the expanded
     * command to {@code dispatch}, which runs it as if the player typed it, or tells the player the usage. Reads the
     * current settings, so {@code /moonbase reload} changes what an existing alias runs.
     */
    public static <P> void run(UtilityCommands.Platform<P> platform, dev.tkkr.moonbase.link.BackendSettings settings,
                               P player, String name, String typed, java.util.function.Consumer<String> dispatch) {
        Alias alias = settings.aliases().get(name).orElse(null);
        if (alias == null || (alias.permission() != null && !platform.allowed(player, alias.permission()))) {
            return;
        }
        Optional<String> command = alias.expand(typed);
        if (command.isEmpty()) {
            String usage = alias.usage();
            platform.message(player, settings.prefix(), settings.messages().getOrDefault(USAGE_KEY, USAGE_FALLBACK),
                    Map.of("usage", usage, "suggestion", ClickArguments.suggestion(usage)));
        } else if (command.get().length() > MAX_COMMAND_LENGTH) {
            platform.message(player, settings.prefix(), settings.messages().getOrDefault(TOO_LONG_KEY,
                    TOO_LONG_FALLBACK), Map.of());
        } else {
            dispatch.accept(command.get());
        }
    }

    /** The command an alias runs, lowercase and without a {@code moonbase:} namespace. */
    static String root(String command) {
        String stripped = command.strip();
        int end = stripped.indexOf(' ');
        String root = (end < 0 ? stripped : stripped.substring(0, end)).toLowerCase(Locale.ROOT);
        return root.startsWith("moonbase:") ? root.substring("moonbase:".length()) : root;
    }

    /** Writes these aliases as flat properties, such as {@code command-alias.devmail}. */
    public void write(Properties values) {
        for (Alias alias : aliases.values()) {
            values.setProperty(PREFIX + alias.name(), alias.run());
            if (alias.parameters() != null) {
                values.setProperty(PREFIX + alias.name() + ".usage", alias.parameters().stream()
                        .map(Parameter::display).collect(Collectors.joining(" ")));
            }
            if (alias.permission() != null) {
                values.setProperty(PREFIX + alias.name() + ".permission", alias.permission());
            }
        }
    }

    /**
     * Reads {@code command-alias.<name>=<command>}, with optional {@code command-alias.<name>.usage} and
     * {@code command-alias.<name>.permission}.
     */
    public static CommandAliases read(Properties values) {
        List<Alias> aliases = new ArrayList<>();
        for (String key : values.stringPropertyNames()) {
            if (!key.startsWith(PREFIX)) {
                continue;
            }
            String name = key.substring(PREFIX.length());
            int dot = name.indexOf('.');
            if (dot >= 0) {
                String field = name.substring(dot + 1);
                if (!field.equals("usage") && !field.equals("permission")) {
                    throw new IllegalArgumentException(key + " is not a setting; use " + PREFIX
                            + "<name>, .usage, or .permission");
                }
                if (!values.containsKey(PREFIX + name.substring(0, dot))) {
                    throw new IllegalArgumentException(key + " has no " + PREFIX + name.substring(0, dot)
                            + " command to run");
                }
                continue;
            }
            aliases.add(alias(name, values.getProperty(key + ".usage"), values.getProperty(key),
                    values.getProperty(key + ".permission")));
        }
        return new CommandAliases(aliases, Set.of());
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CommandAliases that && aliases.equals(that.aliases);
    }

    @Override
    public int hashCode() {
        return aliases.hashCode();
    }
}
