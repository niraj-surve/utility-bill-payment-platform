package com.billpay.gateway.internal;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** HMAC-SHA256 as Razorpay uses it: lower-case hex, compared in constant time. */
final class Hmac {

    private Hmac() {
    }

    static String sha256Hex(byte[] data, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Constant-time comparison: takes as long for a nearly right signature as for a wrong one, so
     * an attacker cannot learn the correct signature byte by byte from response times.
     */
    static boolean matches(byte[] data, String secret, String signature) {
        if (signature == null || secret == null || secret.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(sha256Hex(data, secret).getBytes(StandardCharsets.UTF_8),
                signature.strip().toLowerCase().getBytes(StandardCharsets.UTF_8));
    }
}
