package dev.tkkr.moonbase.link;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

public final class LinkAuthentication {
    public static final String BACKEND = "Moonbase-Backend";
    public static final String NONCE = "Moonbase-Nonce";
    public static final String SIGNATURE = "Moonbase-Signature";
    public static final String CONFIG_PATH = "/v1/config";

    private LinkAuthentication() {
    }

    public static byte[] secret(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Set MOONBASE_LINK_SECRET on Velocity and the linked backend");
        }
        byte[] secret = value.getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalArgumentException("MOONBASE_LINK_SECRET must contain at least 32 bytes");
        }
        return secret;
    }

    public static boolean isBackendId(String id) {
        return id != null && id.matches("[A-Za-z0-9_.-]{1,64}");
    }

    public static String sign(byte[] secret, String direction, String backend, String nonce, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update(("moonbase-v1\n" + direction + "\n" + backend + "\n" + nonce + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(body));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HmacSHA256 is unavailable", impossible);
        }
    }

    public static boolean verify(byte[] secret, String direction, String backend, String nonce, byte[] body,
                                 String signature) {
        if (signature == null || signature.length() != 43) {
            return false;
        }
        return MessageDigest.isEqual(sign(secret, direction, backend, nonce, body).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }
}
