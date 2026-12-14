package dev.tkkr.moonbase.utility;

import java.util.Arrays;
import java.util.Collection;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Operator rules for commands from any plugin, mod, or vanilla, as opposed to {@code utilities.disabled-commands},
 * which switches off Moonbase's own commands. Each server applies them to the commands it owns: backends to theirs and
 * Velocity to its own, because only the owner knows which plugin or mod a command belongs to.
 *
 * <p>{@code disabled} names commands and {@code disabledPlugins} names plugins or mods whose every command is
 * disabled. A player cannot run or see a disabled command unless they hold the allow permission of every rule that
 * disables it: {@code moonbase.allow.command.<name>} or {@code moonbase.allow.plugin.<id>}. {@code hidden} names
 * commands left out of command lists, which players with {@link #SEE_HIDDEN} still see; anyone may run them.
 *
 * <p>Command names are stored as players type them, starting with the slash, so WorldEdit's {@code //br} stays
 * distinct from {@code /br}. A name matches its command under any namespace: {@code /help} matches
 * {@code minecraft:help}, while {@code /minecraft:help} matches only itself.
 */
public record CommandRestrictions(Set<String> disabled, Set<String> disabledPlugins, Set<String> hidden) {
    public static final CommandRestrictions NONE = new CommandRestrictions(Set.of(), Set.of(), Set.of());
    public static final String SEE_HIDDEN = "moonbase.bypass.hidden_commands";
    private static final String PREFIX = "command-restrictions.";
    private static final Pattern PLUGIN = Pattern.compile("[a-z0-9_.-]+");

    public CommandRestrictions {
        disabled = names("disabled", disabled);
        disabledPlugins = plugins(disabledPlugins);
        hidden = names("hidden", hidden);
    }

    /** Reports whether there are any rules to apply. */
    public boolean active() {
        return !disabled.isEmpty() || !disabledPlugins.isEmpty() || !hidden.isEmpty();
    }

    /** Reports whether any rule looks at which plugin or mod owns a command. */
    public boolean needsOwners() {
        return !disabledPlugins.isEmpty();
    }

    /** The permission that lets a player use the disabled command written as {@code name}, such as {@code /help}. */
    public static String commandPermission(String name) {
        return "moonbase.allow.command." + name.substring(1);
    }

    /** The permission that lets a player use every command of the disabled plugin or mod {@code id}. */
    public static String pluginPermission(String id) {
        return "moonbase.allow.plugin." + id;
    }

    /**
     * Reports whether a player cannot run {@code command}, its name as typed without the slash, such as {@code help}
     * or WorldEdit's {@code /br}. {@code owners} are the IDs of the plugins or mods it belongs to, and
     * {@code permitted} tests the player's permissions.
     */
    public boolean blocks(String command, Collection<String> owners, Predicate<String> permitted) {
        String name = normalize(command);
        if (name == null) {
            return false;
        }
        for (String entry : disabled) {
            if (matches(entry, name) && !permitted.test(commandPermission(entry))) {
                return true;
            }
        }
        for (String owner : owners) {
            String id = plugin(owner);
            if (disabledPlugins.contains(id) && !permitted.test(pluginPermission(id))) {
                return true;
            }
        }
        int colon = name.indexOf(':');
        if (colon > 1) {
            String namespace = name.substring(1, colon);
            return disabledPlugins.contains(namespace) && !permitted.test(pluginPermission(namespace));
        }
        return false;
    }

    /** Reports whether {@code command} is left out of the command list a player receives. */
    public boolean hides(String command, Collection<String> owners, Predicate<String> permitted) {
        if (blocks(command, owners, permitted)) {
            return true;
        }
        String name = normalize(command);
        return name != null && hidden.stream().anyMatch(entry -> matches(entry, name)) && !permitted.test(SEE_HIDDEN);
    }

    private static boolean matches(String entry, String name) {
        int colon = name.indexOf(':');
        return entry.equals(name) || (colon > 0 && entry.equals("/" + name.substring(colon + 1)));
    }

    private static String normalize(String command) {
        if (command == null || command.isBlank()) {
            return null;
        }
        return "/" + command.strip().toLowerCase(Locale.ROOT);
    }

    /** Writes these rules as flat properties, such as {@code command-restrictions.disabled}. */
    public void write(Properties values) {
        values.setProperty(PREFIX + "disabled", String.join(",", new TreeSet<>(disabled)));
        values.setProperty(PREFIX + "disabled-plugins", String.join(",", new TreeSet<>(disabledPlugins)));
        values.setProperty(PREFIX + "hidden", String.join(",", new TreeSet<>(hidden)));
    }

    /** Reads rules written by {@link #write}; a missing property is an empty list. */
    public static CommandRestrictions read(Properties values) {
        return new CommandRestrictions(list(values, "disabled"), list(values, "disabled-plugins"), list(values, "hidden"));
    }

    /** The properties for a new standalone {@code config.properties}, in their documented order. */
    public static java.util.Map<String, String> defaultProperties() {
        var ordered = new java.util.LinkedHashMap<String, String>();
        for (String key : java.util.List.of("disabled", "disabled-plugins", "hidden")) {
            ordered.put(PREFIX + key, "");
        }
        return ordered;
    }

    private static Set<String> list(Properties values, String key) {
        return Arrays.stream(values.getProperty(PREFIX + key, "").split(",")).map(String::strip)
                .filter(entry -> !entry.isEmpty()).collect(Collectors.toSet());
    }

    /**
     * Normalizes command names to how players type them: lowercase and starting with the slash, which is optional in
     * the settings. {@code help} and {@code /help} are the same command, while WorldEdit's {@code //br} keeps both
     * slashes. Normalizing a normalized name changes nothing.
     */
    private static Set<String> names(String setting, Set<String> names) {
        return names.stream().map(entry -> {
            String name = entry == null ? "" : entry.strip().toLowerCase(Locale.ROOT);
            name = name.startsWith("/") ? name : "/" + name;
            if (name.length() == 1 || name.chars().anyMatch(Character::isWhitespace) || name.startsWith("/:")
                    || name.endsWith(":")) {
                throw new IllegalArgumentException("command-restrictions." + setting + " entry " + entry
                        + " is not a command name");
            }
            return name;
        }).collect(Collectors.toUnmodifiableSet());
    }

    private static Set<String> plugins(Set<String> ids) {
        return ids.stream().map(entry -> {
            String id = entry == null ? "" : plugin(entry);
            if (!PLUGIN.matcher(id).matches()) {
                throw new IllegalArgumentException("command-restrictions.disabled-plugins entry " + entry
                        + " is not a plugin or mod ID");
            }
            return id;
        }).collect(Collectors.toUnmodifiableSet());
    }

    /** A plugin's or mod's ID as rules name it: lowercase, with spaces as underscores, as in command namespaces. */
    public static String plugin(String id) {
        return id.strip().toLowerCase(Locale.ROOT).replace(' ', '_');
    }
}
