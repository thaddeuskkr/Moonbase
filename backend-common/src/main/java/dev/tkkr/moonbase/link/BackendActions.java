package dev.tkkr.moonbase.link;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;

public final class BackendActions {
    public static final String CHANNEL = "moonbase:action";
    public static final int MAX_BYTES = 8192;
    private static final long MAX_AGE_MILLIS = 10_000;

    /**
     * Velocity requests, replies, presence samples and public backend notices. {@code TRAVEL_START} checks the player's teleport
     * cooldown and starts the warmup, replying with nothing or with the warmup's token and length in milliseconds;
     * {@code TRAVEL_CHECK} confirms that warmup, and {@code TRAVEL_DONE} starts the cooldown after the teleport.
     */
    /** The value a safe teleport, {@link Type#TELEPORT_SAFE}, returns when there was nowhere safe to land. */
    public static final String UNSAFE = "unsafe";

    /**
     * {@link Type#TELEPORT_SAFE} moves the carrier to a player with the safe-landing check, and {@link Type#LANDING}
     * asks the carrier's server whether the carrier stands somewhere safe to land. A check with "check" returns
     * "unsafe " and the encoded position on refusal. A retry supplies that position in place of "check".
     * Local trips send an UNSAFE_LANDING notice to Velocity, which can return the code via CONFIRM_LANDING.
     */
    public enum Type {
        TELEPORT, TELEPORT_SAFE, LANDING, UNSAFE_LANDING, CONFIRM_LANDING, TELEPORT_POSITION, TELEPORT_COORDINATES,
        TELEPORT_OFFLINE, TELEPORT_PUBLIC_LOGOUT, TELEPORT_PRIVATE_LOGOUT, POSITION, PREVIOUS, BACK,
        TRAVEL_START, TRAVEL_CHECK, TRAVEL_DONE, VANISH, COMMAND, SIGNED_INPUT, SUCCESS, FAILURE, DEATH, ADVANCEMENT, PREFERENCES, MENU, GROUP_HOME, PRESENCE,
        HELD_ITEM, POWERTOOL_ITEMS, POWERTOOL_USE, POWERTOOL_RUN, DIALOG, HOME_MENU, HOME_ACTION, DIALOG_CLICK, COMBAT_CHECK, GROUP_HOME_NAMES
    }

    public record Action(UUID request, Type type, String value) {
        public Action(Type type, String value) {
            this(UUID.randomUUID(), type, value);
        }

        @Override public String toString() {
            return "Action[request=" + request + ", type=" + type + "]";
        }
    }

    private final byte[] secret;
    private final MoonbaseLog log;
    private final ConcurrentHashMap<UUID, Long> accepted = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong nextCleanup = new java.util.concurrent.atomic.AtomicLong();

    public BackendActions(byte[] secret) {
        this(secret, MoonbaseLog.NONE);
    }

    /** Creates a codec that reports rejected frames to {@code log}, at most once a minute per cause. */
    public BackendActions(byte[] secret, MoonbaseLog log) {
        this.secret = secret.clone();
        this.log = log;
    }

    /** A public death notice travels back on the victim's connection, independently of command replies. */
    public byte[] death(UUID victim, String text) {
        return notice(victim, Type.DEATH, text);
    }

    public byte[] advancement(UUID player, String text) {
        return notice(player, Type.ADVANCEMENT, text);
    }

    private byte[] notice(UUID player, Type type, String text) {
        int limit = Math.min(2000, text.length());
        if (limit > 0 && Character.isHighSurrogate(text.charAt(limit - 1))) {
            limit--;
        }
        return encode(player, new Action(type, text.substring(0, limit)));
    }

    public byte[] encode(UUID carrier, Action action) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (var writer = new DataOutputStream(bytes)) {
                writer.writeLong(action.request().getMostSignificantBits());
                writer.writeLong(action.request().getLeastSignificantBits());
                writer.writeLong(System.currentTimeMillis());
                writer.writeUTF(action.type().name());
                writer.writeUTF(action.value());
                writer.write(LinkAuthentication.sign(secret, direction(action.type()), carrier.toString(),
                        action.request().toString(), bytes.toByteArray()).getBytes(StandardCharsets.US_ASCII));
            }
            if (bytes.size() > MAX_BYTES) {
                throw new IllegalArgumentException("Action exceeds the network payload limit");
            }
            return bytes.toByteArray();
        } catch (IOException error) {
            throw new IllegalArgumentException("Could not encode action", error);
        }
    }

    public Action decode(UUID carrier, byte[] frame, boolean expectReply) {
        if (frame.length <= 43 || frame.length > MAX_BYTES) {
            reject("size", "an action frame of " + frame.length + " bytes", carrier,
                    "Check that Velocity and this server run the same Moonbase version");
            return null;
        }
        int length = frame.length - 43;
        try (var reader = new DataInputStream(new ByteArrayInputStream(frame, 0, length))) {
            UUID request = new UUID(reader.readLong(), reader.readLong());
            long timestamp = reader.readLong();
            Type type = Type.valueOf(reader.readUTF());
            String value = reader.readUTF();
            if (reader.available() != 0 || reply(type) != expectReply) {
                reject("format", "a malformed " + type + " action frame", carrier,
                        "Check that Velocity and this server run the same Moonbase version");
                return null;
            }
            long skew = System.currentTimeMillis() - timestamp;
            if (Math.abs(skew) > MAX_AGE_MILLIS) {
                reject("clock", "a " + type + " action frame " + Math.abs(skew) / 1000 + " seconds "
                        + (skew > 0 ? "old" : "in the future"), carrier,
                        "Synchronize the system clocks of Velocity and its backends");
                return null;
            }
            String signature = new String(frame, length, 43, StandardCharsets.US_ASCII);
            if (!LinkAuthentication.verify(secret, direction(type), carrier.toString(), request.toString(),
                    Arrays.copyOf(frame, length), signature)) {
                reject("signature", "a " + type + " action frame with an invalid signature", carrier,
                        "Check that MOONBASE_LINK_SECRET is identical on Velocity and every backend");
                return null;
            }
            Action action = new Action(request, type, value);
            return notice(type) && !acceptOnce(carrier, action) ? null : action;
        } catch (IOException | IllegalArgumentException malformed) {
            reject("format", "a malformed action frame", carrier,
                    "Check that Velocity and this server run the same Moonbase version");
            return null;
        }
    }

    private void reject(String cause, String frame, UUID carrier, String advice) {
        log.warnLimited("action-" + cause, "Moonbase ignored " + frame + " for player " + carrier + ". " + advice + ".");
    }

    public byte[] execute(UUID carrier, byte[] frame, BiPredicate<Type, String> executor) {
        return executeWithReply(carrier, frame, (type, value) -> executor.test(type, value) ? "" : null);
    }

    public byte[] executeWithReply(UUID carrier, byte[] frame, BiFunction<Type, String, String> executor) {
        Action action = decode(carrier, frame, false);
        if (action == null || !acceptOnce(carrier, action)) {
            return null;
        }
        String result;
        try {
            result = executor.apply(action.type(), action.value());
        } catch (IllegalArgumentException malformed) {
            result = null;
        }
        return encode(carrier, new Action(action.request(), result == null ? Type.FAILURE : Type.SUCCESS,
                result == null ? "" : result));
    }

    private boolean acceptOnce(UUID carrier, Action action) {
        long now = System.currentTimeMillis();
        // Presence reports arrive for every online player. Avoid scanning the replay cache for every report.
        long next = nextCleanup.get();
        if (accepted.size() >= 256 && now >= next && nextCleanup.compareAndSet(next, now + 1000)) {
            accepted.values().removeIf(expires -> expires < now);
        }
        if (accepted.putIfAbsent(action.request(), now + MAX_AGE_MILLIS * 2) != null) {
            reject("replay", "a repeated " + action.type() + " action frame", carrier,
                    "Each request is applied once; repeated frames are dropped");
            return false;
        }
        return true;
    }

    private static String direction(Type type) {
        return CHANNEL + (reply(type) ? "/reply" : "/request");
    }

    private static boolean reply(Type type) {
        return type == Type.SUCCESS || type == Type.FAILURE || notice(type);
    }

    private static boolean notice(Type type) {
        return type == Type.UNSAFE_LANDING || type == Type.DEATH || type == Type.ADVANCEMENT
                || type == Type.PRESENCE || type == Type.POWERTOOL_USE || type == Type.DIALOG_CLICK;
    }
}
