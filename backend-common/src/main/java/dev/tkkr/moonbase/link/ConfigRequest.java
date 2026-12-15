package dev.tkkr.moonbase.link;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.UUID;

/** The signed nonce binds a poll to its timestamp and the two payloads already held by the peers. */
public record ConfigRequest(long timestamp, UUID id, String settings, String report) {
    public static final long MAX_SKEW = 10_000;
    /**
     * Velocity's reply to an authentic request that is outside the clock window or repeated. The signed body is
     * Velocity's clock in epoch milliseconds, so the backend can report the skew.
     */
    public static final int STALE = 425;

    public static ConfigRequest parse(String value) {
        if (value == null || value.length() > 150) {
            return null;
        }
        String[] parts = value.split(":", -1);
        if (parts.length != 4 || !parts[2].matches("[A-Za-z0-9_-]{0,43}")
                || !parts[3].matches("[A-Za-z0-9_-]{43}")) {
            return null;
        }
        try {
            return new ConfigRequest(Long.parseLong(parts[0]), UUID.fromString(parts[1]), parts[2], parts[3]);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    public String nonce() {
        return timestamp + ":" + id + ":" + settings + ":" + report;
    }

    public static String revision(byte[] bytes) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
