package dev.tkkr.moonbase.utility;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Messages sent to every player on a schedule. Velocity sends them across the network from the {@code announcements}
 * section of {@code config.yml}, and standalone backends from the {@code announcements.} properties in
 * {@code config.properties}. Linked backends never announce.
 *
 * <p>Each line of an announcement is shown through {@code format}, where {@code <prefix>} and {@code <message>}
 * stand for the prefix and the line. Both are operator MiniMessage. {@code <player>}, {@code <server>}, and
 * {@code <online>} are the recipient's name and server and the number of players online, inserted as plain text.
 */
public record Announcements(boolean enabled, int intervalSeconds, boolean random, int minimumPlayers, String prefix,
                            String format, List<Entry> messages) {
    public static final String DEFAULT_PREFIX =
            "<dark_gray>[</dark_gray><gold>Announcement</gold><dark_gray>]</dark_gray> ";
    public static final String DEFAULT_FORMAT = "<prefix><message>";
    public static final Announcements DISABLED = new Announcements(false, 300, false, 1, DEFAULT_PREFIX,
            DEFAULT_FORMAT, List.of());

    /**
     * One announcement. {@code text} may hold several lines separated by a newline. A null {@code prefix} or
     * {@code format} uses the section's own; an empty {@code servers} sends it to every server.
     */
    public record Entry(String text, String prefix, String format, Set<String> servers) {
        public Entry {
            if (text == null || text.isBlank()) {
                throw new IllegalArgumentException("announcements.messages entries need text");
            }
            // A YAML block scalar ends with a newline, which would otherwise send an empty last line.
            text = text.replace("\r\n", "\n").stripTrailing();
            servers = servers == null ? Set.of() : servers.stream()
                    .map(server -> Objects.requireNonNull(server, "announcement server").strip().toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
        }

        public Entry(String text) {
            this(text, null, null, Set.of());
        }

        /** The lines to send, each shown through the format. */
        public List<String> lines() {
            return List.of(text.split("\n", -1));
        }

        /** Reports whether players on {@code server} receive this announcement. */
        public boolean reaches(String server) {
            return servers.isEmpty() || (server != null && servers.contains(server.toLowerCase(Locale.ROOT)));
        }

        /** Renders {@code line} through this entry's format and prefix, or the section's. */
        public String render(Announcements section, String line) {
            String template = format == null ? section.format() : format;
            return template.replace("<prefix>", prefix == null ? section.prefix() : prefix).replace("<message>", line);
        }
    }

    public Announcements {
        if (intervalSeconds < 10 || intervalSeconds > 86_400) {
            throw new IllegalArgumentException("announcements.interval-seconds must be between 10 and 86400");
        }
        if (minimumPlayers < 0 || minimumPlayers > 10_000) {
            throw new IllegalArgumentException("announcements.min-players must be between 0 and 10000");
        }
        Objects.requireNonNull(prefix, "announcements.prefix");
        if (format == null || !format.contains("<message>")) {
            throw new IllegalArgumentException("announcements.format must contain <message>");
        }
        messages = List.copyOf(Objects.requireNonNull(messages, "announcements.messages"));
        messages.forEach(entry -> {
            if (entry.format() != null && !entry.format().contains("<message>")) {
                throw new IllegalArgumentException("an announcement's format must contain <message>");
            }
        });
    }

    /** Reads {@code order}: {@code sequential} or {@code random}. */
    public static boolean random(String order) {
        return switch (order == null ? "" : order.strip().toLowerCase(Locale.ROOT)) {
            case "sequential" -> false;
            case "random" -> true;
            default -> throw new IllegalArgumentException("announcements.order must be sequential or random");
        };
    }

    /**
     * Writes these settings as {@code announcements.} properties, numbering messages from 1. Standalone servers
     * have no server names, so per-server announcements are not written.
     */
    public void write(Properties values) {
        values.setProperty("announcements.enabled", Boolean.toString(enabled));
        values.setProperty("announcements.interval-seconds", Integer.toString(intervalSeconds));
        values.setProperty("announcements.order", random ? "random" : "sequential");
        values.setProperty("announcements.min-players", Integer.toString(minimumPlayers));
        values.setProperty("announcements.prefix", prefix);
        values.setProperty("announcements.format", format);
        for (int index = 0; index < messages.size(); index++) {
            Entry entry = messages.get(index);
            String key = "announcements.message." + (index + 1);
            values.setProperty(key, entry.text());
            if (entry.prefix() != null) {
                values.setProperty(key + ".prefix", entry.prefix());
            }
            if (entry.format() != null) {
                values.setProperty(key + ".format", entry.format());
            }
        }
    }

    /**
     * Reads settings written by {@link #write}, using the default for each missing property. Messages are
     * {@code announcements.message.<number>}, sent in number order, with optional {@code .prefix} and {@code .format}.
     */
    public static Announcements read(Properties values) {
        Map<Integer, Entry> entries = new TreeMap<>();
        for (String key : values.stringPropertyNames()) {
            if (!key.startsWith("announcements.message.")) {
                continue;
            }
            String number = key.substring("announcements.message.".length());
            if (number.contains(".")) {
                continue;
            }
            int index;
            try {
                index = Integer.parseInt(number);
            } catch (NumberFormatException malformed) {
                throw new IllegalArgumentException(key + " must be numbered, such as announcements.message.1");
            }
            entries.put(index, new Entry(values.getProperty(key), values.getProperty(key + ".prefix"),
                    values.getProperty(key + ".format"), Set.of()));
        }
        Announcements defaults = DISABLED;
        return new Announcements(flag(values, "announcements.enabled", defaults.enabled),
                number(values, "announcements.interval-seconds", defaults.intervalSeconds),
                random(values.getProperty("announcements.order", "sequential")),
                number(values, "announcements.min-players", defaults.minimumPlayers),
                values.getProperty("announcements.prefix", defaults.prefix),
                values.getProperty("announcements.format", defaults.format), new ArrayList<>(entries.values()));
    }

    /** The default properties for a new standalone {@code config.properties}, in their documented order. */
    public static Map<String, String> defaultProperties() {
        Properties values = new Properties();
        DISABLED.write(values);
        var ordered = new LinkedHashMap<String, String>();
        for (String key : List.of("announcements.enabled", "announcements.interval-seconds", "announcements.order",
                "announcements.min-players", "announcements.prefix", "announcements.format")) {
            ordered.put(key, values.getProperty(key));
        }
        return ordered;
    }

    private static int number(Properties values, String key, int fallback) {
        String value = values.getProperty(key);
        try {
            return value == null ? fallback : Integer.parseInt(value.strip());
        } catch (NumberFormatException malformed) {
            throw new IllegalArgumentException(key + " must be a whole number");
        }
    }

    private static boolean flag(Properties values, String key, boolean fallback) {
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
}
