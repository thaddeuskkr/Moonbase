package dev.tkkr.moonbase.velocity.discord;

import com.velocitypowered.api.proxy.Player;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Predicate;

/** Private state belonging to the single proxy that owns the bot. Only completed links survive a restart. */
final class DiscordState {
    private record Challenge(Player player, long expires) {}

    private final Path file;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Challenge> challenges = new HashMap<>();
    private final Properties values = new Properties();

    DiscordState(Path file, Clock clock) throws IOException {
        this.file = file;
        this.clock = clock;
        if (!Files.notExists(file)) {
            try (var in = Files.newInputStream(file)) {
                values.load(in);
            }
        }
    }

    synchronized String issue(Player player) {
        expire();
        challenges.values().removeIf(challenge -> challenge.player().getUniqueId().equals(player.getUniqueId()));
        if (account(player.getUniqueId()) != null) {
            return null;
        }
        byte[] bytes = new byte[10];
        random.nextBytes(bytes);
        String code = HexFormat.of().formatHex(bytes);
        challenges.put(code, new Challenge(player, clock.millis() + 300_000));
        return code;
    }

    synchronized void expire() {
        challenges.values().removeIf(c -> clock.millis() >= c.expires() || !c.player().isActive());
    }

    synchronized Player link(String code, String account, Predicate<Player> eligible) throws IOException {
        expire();
        Challenge challenge = challenges.get(code);
        if (challenge == null || minecraft(account) != null || !eligible.test(challenge.player())) {
            return null;
        }
        Player player = challenge.player();
        if (account(player.getUniqueId()) != null) {
            return null;
        }
        save("link." + player.getUniqueId(), account);
        challenges.remove(code);
        return player;
    }

    synchronized String account(UUID id) {
        return values.getProperty("link." + id);
    }

    synchronized UUID minecraft(String account) {
        for (String key : values.stringPropertyNames()) {
            if (key.startsWith("link.") && account.equals(values.getProperty(key))) {
                return UUID.fromString(key.substring(5));
            }
        }
        return null;
    }

    synchronized void unlink(UUID id) throws IOException {
        challenges.values().removeIf(c -> c.player().getUniqueId().equals(id));
        if (account(id) != null) {
            save("link." + id, null);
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
        } else {
            next.setProperty(key, value);
        }
        Path temp = Files.createTempFile(file.getParent(), "discord", ".tmp");
        try {
            try (var output = Files.newOutputStream(temp)) {
                next.store(output, "Moonbase Discord links and status messages");
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            values.clear();
            values.putAll(next);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
