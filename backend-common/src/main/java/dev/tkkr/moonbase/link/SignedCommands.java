package dev.tkkr.moonbase.link;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** One-use decisions armed through the authenticated backend action channel. */
public final class SignedCommands {
    private static final long TTL_MILLIS = 10_000;

    public record Decision(String original, String replacement) {
    }

    private record Pending(long deadline, Decision decision) {
    }

    private final Map<UUID, ArrayDeque<Pending>> pending = new ConcurrentHashMap<>();

    public static String encode(Decision decision) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (var output = new DataOutputStream(bytes)) {
                output.writeUTF(decision.original());
                output.writeBoolean(decision.replacement() != null);
                if (decision.replacement() != null) {
                    output.writeUTF(decision.replacement());
                }
            }
            return Base64.getEncoder().encodeToString(bytes.toByteArray());
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Could not encode the signed command", invalid);
        }
    }

    public boolean arm(UUID connectionPlayer, String payload) {
        try (var input = new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(payload)))) {
            Decision decision = new Decision(input.readUTF(), input.readBoolean() ? input.readUTF() : null);
            if (input.available() != 0 || decision.original().isBlank()) {
                return false;
            }
            pending.compute(connectionPlayer, (player, frames) -> {
                long now = System.currentTimeMillis();
                if (frames == null) {
                    frames = new ArrayDeque<>();
                }
                frames.removeIf(existing -> existing.deadline() < now);
                frames.add(new Pending(now + TTL_MILLIS, decision));
                return frames;
            });
            return true;
        } catch (IOException | IllegalArgumentException malformed) {
            return false;
        }
    }

    public Decision take(UUID player, String original) {
        Decision[] result = new Decision[1];
        pending.computeIfPresent(player, (ignored, frames) -> {
            long now = System.currentTimeMillis();
            for (Iterator<Pending> iterator = frames.iterator(); iterator.hasNext();) {
                Pending frame = iterator.next();
                if (frame.deadline() < now) {
                    iterator.remove();
                } else if (frame.decision().original().equals(original)) {
                    result[0] = frame.decision();
                    iterator.remove();
                    break;
                }
            }
            return frames.isEmpty() ? null : frames;
        });
        return result[0];
    }

    public void forget(UUID player) {
        pending.remove(player);
    }
}
