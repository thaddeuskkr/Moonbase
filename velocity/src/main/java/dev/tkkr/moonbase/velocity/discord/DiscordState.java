package dev.tkkr.moonbase.velocity.discord;

import com.velocitypowered.api.proxy.Player;
import dev.tkkr.moonbase.core.service.AtomicFiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Predicate;

/** Private state belonging to the single proxy that owns the bot. Only completed links survive a restart. */
final class DiscordState {
    // Omit 0, O, 1, I and L so players can read a code on one device and type it on another.
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int MAX_FAILURES = 5;
    private static final long WINDOW_MILLIS = 60_000;
    private record Challenge(Player player, long expires) {}

    private final Path file;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Challenge> challenges = new HashMap<>();
    private final Map<String, ArrayDeque<Long>> failures = new HashMap<>();
    private final Properties values = new Properties();
    private final Map<String, UUID> players = new HashMap<>();

    DiscordState(Path file, Clock clock) throws IOException {
        this.file = file;
        this.clock = clock;
        if (!Files.notExists(file)) {
            try (var in = Files.newInputStream(file)) {
                values.load(in);
            }
            for (String key : values.stringPropertyNames()) {
                if (key.startsWith("link.")) players.put(values.getProperty(key), UUID.fromString(key.substring(5)));
            }
        }
    }

    synchronized String issue(Player player) {
        expire();
        if (account(player.getUniqueId()) != null) return null;
        String code;
        do {
            code = group() + "-" + group();
        } while (challenges.containsKey(code));
        challenges.values().removeIf(challenge -> challenge.player().getUniqueId().equals(player.getUniqueId()));
        challenges.put(code, new Challenge(player, clock.millis() + 300_000));
        return code;
    }

    private String group() {
        var part = new StringBuilder(4);
        for (int i = 0; i < 4; i++) part.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return part.toString();
    }

    private static String normalize(String input) {
        String code = input.strip();
        if (!code.matches("[a-zA-Z2-9]{4}[- ]?[a-zA-Z2-9]{4}")) return "";
        return (code.substring(0, 4) + "-" + code.substring(code.length() - 4)).toUpperCase(Locale.ROOT);
    }

    synchronized void expire() {
        long now = clock.millis();
        challenges.values().removeIf(c -> now >= c.expires() || !c.player().isActive());
        failures.values().removeIf(times -> times.getLast() <= now - WINDOW_MILLIS);
    }

    synchronized boolean limited(String account) {
        var times = failures.get(account);
        if (times == null) return false;
        long cutoff = clock.millis() - WINDOW_MILLIS;
        while (!times.isEmpty() && times.getFirst() <= cutoff) times.removeFirst();
        if (times.isEmpty()) failures.remove(account);
        return times.size() >= MAX_FAILURES;
    }

    synchronized Player link(String input, String account, Predicate<Player> eligible) throws IOException {
        if (limited(account)) return null;
        String code = normalize(input);
        Challenge challenge = challenges.get(code);
        if (challenge == null || clock.millis() >= challenge.expires() || !challenge.player().isActive()
                || minecraft(account) != null || !eligible.test(challenge.player())
                || account(challenge.player().getUniqueId()) != null) {
            failures.computeIfAbsent(account, ignored -> new ArrayDeque<>()).addLast(clock.millis());
            return null;
        }
        Player player = challenge.player();
        save("link." + player.getUniqueId(), account);
        players.put(account, player.getUniqueId());
        failures.remove(account);
        challenges.remove(code);
        return player;
    }

    synchronized String account(UUID id) {
        return values.getProperty("link." + id);
    }

    synchronized String notifications(UUID id) {
        String recipient = values.getProperty("notify." + id);
        return recipient != null && recipient.equals(account(id)) ? recipient : null;
    }

    synchronized boolean notifications(UUID id, boolean enabled) throws IOException {
        String recipient = account(id);
        if (recipient == null) return false;
        save("notify." + id, enabled ? recipient : null);
        return true;
    }

    synchronized UUID minecraft(String account) {
        return players.get(account);
    }

    synchronized void unlink(UUID id) throws IOException {
        challenges.values().removeIf(c -> c.player().getUniqueId().equals(id));
        String account = account(id);
        if (account != null) {
            save("link." + id, null);
            players.remove(account);
        }
    }

    synchronized void unlink(String account) throws IOException {
        UUID id = minecraft(account);
        if (id != null) {
            unlink(id);
        }
    }

    synchronized String board(String channel) {
        return values.getProperty("status." + channel);
    }

    synchronized void board(String channel, String message) throws IOException {
        save("status." + channel, message);
    }

    private void save(String key, String value) throws IOException {
        var next = new Properties();
        next.putAll(values);
        if (value == null) {
            next.remove(key);
            if (key.startsWith("link.")) next.remove("notify." + key.substring(5));
        } else {
            next.setProperty(key, value);
        }
        AtomicFiles.replace(file, temporary -> {
            try (var output = Files.newOutputStream(temporary)) {
                next.store(output, "Moonbase Discord links and status messages");
            }
        });
        values.clear();
        values.putAll(next);
    }
}
