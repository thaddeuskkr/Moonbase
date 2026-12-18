package dev.tkkr.moonbase.utility;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** One command per player and registry item ID. Only the command authority holds the command text. */
public final class PowerTools {
    // Leave room for authentication and framing around the comma-separated ASCII registry IDs.
    private static final int MAX_ITEM_LIST_LENGTH = 8000;
    private static final Pattern ITEM = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private final Path file;
    private final Map<UUID, Map<String, String>> bindings = new ConcurrentHashMap<>();
    private final Set<UUID> paused = ConcurrentHashMap.newKeySet();

    public PowerTools(Path directory) throws IOException {
        file = directory.resolve("powertools.properties");
        if (Files.notExists(file)) {
            return;
        }
        Properties data = new Properties();
        try (var reader = Files.newBufferedReader(file)) {
            data.load(reader);
            for (String key : data.stringPropertyNames()) {
                String[] parts = key.split("/", 2);
                String command = data.getProperty(key);
                if (parts.length == 2 && parts[1].equals("paused") && command.equals("true")) {
                    paused.add(UUID.fromString(parts[0]));
                    continue;
                }
                if (parts.length != 2 || !validItem(parts[1]) || !validCommand(command)) {
                    throw new IOException("Invalid power tool in " + file);
                }
                bindings.computeIfAbsent(UUID.fromString(parts[0]), ignored -> new HashMap<>()).put(parts[1], command);
            }
            for (var tools : bindings.values()) {
                if (String.join(",", tools.keySet()).length() > MAX_ITEM_LIST_LENGTH) {
                    throw new IOException("Too many power tools for one player in " + file);
                }
            }
            bindings.replaceAll((id, tools) -> Map.copyOf(tools));
        } catch (IllegalArgumentException malformed) {
            throw new IOException("Invalid power tool in " + file, malformed);
        }
    }

    public Map<String, String> forPlayer(UUID id) {
        return bindings.getOrDefault(id, Map.of());
    }

    public Map<String, String> activeForPlayer(UUID id) {
        return paused.contains(id) ? Map.of() : forPlayer(id);
    }

    public synchronized void toggle(UUID id, ActivityCommands.Messages messages) throws IOException {
        boolean pause = !paused.contains(id);
        save(id, forPlayer(id), pause);
        if (pause) {
            messages.send("powertool-disabled", "<yellow>Power tools disabled. Your bindings are saved.</yellow>");
        } else {
            messages.send("powertool-enabled", "<green>Power tools enabled.</green>");
        }
    }

    public static boolean validItem(String item) {
        return item != null && !item.equals("minecraft:air") && ITEM.matcher(item).matches();
    }

    private static boolean validCommand(String command) {
        if (command.isBlank() || command.length() > CommandAliases.MAX_COMMAND_LENGTH
                || command.chars().anyMatch(Character::isISOControl)) {
            return false;
        }
        String root = command.split(" ", 2)[0].toLowerCase(Locale.ROOT);
        return !UtilityCommands.canonical(root.substring(root.lastIndexOf(':') + 1)).equals("powertool");
    }

    public synchronized void edit(UUID id, String item, String input, ActivityCommands.Messages messages) throws IOException {
        var tools = new HashMap<>(forPlayer(id));
        if (input.equalsIgnoreCase("d:")) {
            save(id, Map.of());
            messages.send("powertool-cleared", "<yellow>Removed all your power tools.</yellow>");
        } else if (!validItem(item)) {
            messages.send("powertool-air", "<red>Hold an item in your main hand.</red>");
        } else if (input.isEmpty() || input.equalsIgnoreCase("l:")) {
            String command = tools.get(item);
            if (command == null) {
                messages.send("powertool-empty", "<gray>No command is bound to <item>.</gray>", Map.of("item", item));
            } else if (input.isEmpty()) {
                tools.remove(item);
                save(id, tools);
                messages.send("powertool-removed", "<yellow>Removed the command from <item>.</yellow>", Map.of("item", item));
            } else {
                messages.send("powertool-show", "<gray><item> runs /<command>.</gray>", Map.of("item", item, "command", command));
            }
        } else {
            String command = input.startsWith("/") ? input.substring(1).stripLeading() : input;
            if (!validCommand(command)) {
                messages.send("powertool-invalid", "<red>Enter one command other than /powertool or /pt.</red>");
                return;
            }
            tools.put(item, command);
            // The linked backend receives the item IDs in a single bounded action frame.
            if (String.join(",", tools.keySet()).length() > MAX_ITEM_LIST_LENGTH) {
                messages.send("powertool-limit", "<red>Remove a power tool before adding another.</red>");
                return;
            }
            save(id, tools);
            var values = Map.of("item", item, "command", command);
            if (paused.contains(id)) {
                messages.send("powertool-bound-paused",
                        "<yellow>Bound /<command> to <item>. Power tools are still disabled.</yellow>", values);
            } else {
                messages.send("powertool-bound", "<green>Left-click with <item> to run /<command>.</green>", values);
            }
        }
    }

    private void save(UUID id, Map<String, String> tools) throws IOException {
        save(id, tools, paused.contains(id));
    }

    private void save(UUID id, Map<String, String> tools, boolean pause) throws IOException {
        Properties data = new Properties();
        // Registry IDs always contain a colon, so the paused key cannot collide with an item.
        paused.forEach(owner -> data.setProperty(owner + "/paused", "true"));
        if (pause) {
            data.setProperty(id + "/paused", "true");
        } else {
            data.remove(id + "/paused");
        }
        bindings.forEach((owner, current) -> {
            if (!id.equals(owner)) {
                current.forEach((item, command) -> data.setProperty(owner + "/" + item, command));
            }
        });
        tools.forEach((item, command) -> data.setProperty(id + "/" + item, command));
        Path temp = Files.createTempFile(file.getParent(), "powertools", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temp)) {
                data.store(writer, "Moonbase power tools");
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
        if (pause) {
            paused.add(id);
        } else {
            paused.remove(id);
        }
        if (tools.isEmpty()) {
            bindings.remove(id);
        } else {
            bindings.put(id, Map.copyOf(tools));
        }
    }
}
