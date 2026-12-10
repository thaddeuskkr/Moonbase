package dev.tkkr.moonbase.core.model;

import dev.tkkr.moonbase.placeholder.PlaceholderProtocol;
import dev.tkkr.moonbase.placeholder.PlaceholderToken;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

public record ResolvedPlaceholder(String token, String value, boolean playerInput) {
    static final String MARKER_PREFIX = "moonbase:placeholder:";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    public ResolvedPlaceholder {
        if (PlaceholderToken.parse(token) == null || value.length() > PlaceholderProtocol.MAX_VALUE_LENGTH) {
            throw new IllegalArgumentException("Invalid resolved placeholder");
        }
    }

    String marker() {
        return MARKER_PREFIX + (playerInput ? "1" : "0") + ':' + encode(token) + ':' + encode(value);
    }

    static ResolvedPlaceholder fromMarker(String marker) {
        if (marker.length() > MARKER_PREFIX.length() + 3
                + (PlaceholderToken.MAX_LENGTH + PlaceholderProtocol.MAX_VALUE_LENGTH) * 4) {
            return null;
        }
        String[] parts = marker.substring(MARKER_PREFIX.length()).split(":", -1);
        if (parts.length != 3 || !parts[0].equals("0") && !parts[0].equals("1")
                || parts[1].length() > PlaceholderToken.MAX_LENGTH * 4
                || parts[2].length() > PlaceholderProtocol.MAX_VALUE_LENGTH * 4) {
            return null;
        }
        try {
            return new ResolvedPlaceholder(decode(parts[1]), decode(parts[2]), parts[0].equals("1"));
        } catch (IllegalArgumentException invalidMarker) {
            return null;
        }
    }

    private static String encode(String text) {
        return ENCODER.encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String text) {
        return new String(DECODER.decode(text), StandardCharsets.UTF_8);
    }
}
