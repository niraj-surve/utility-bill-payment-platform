package com.billpay.shared;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Field-level encryption for sensitive values such as consumer numbers (ADR-015).
 * <ul>
 *   <li>{@link #encrypt}: AES-256-GCM. A fresh random 12-byte IV each time, so the same value
 *       never encrypts the same way twice. GCM also detects any change to the stored text.</li>
 *   <li>{@link #blindIndex}: HMAC-SHA256 with a separate key. The same value always gives the
 *       same result, so the database can find it, but the result cannot be turned back into
 *       the value.</li>
 * </ul>
 * The stored form is {@code <keyId>:<base64(iv + ciphertext + tag)>}; the key id says which key
 * to decrypt with, so keys can be rotated later. The {@code context} (for example
 * "billing.consumer_number") is bound into the encryption, so a value copied from one column into
 * another will not decrypt.
 */
public class FieldEncryption {

    /** Where the keys come from: files locally, a managed key service in a real deployment. */
    public interface KeyProvider {
        String dataKeyId();

        SecretKey dataKey();

        SecretKey blindIndexKey();
    }

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final KeyProvider keys;

    public FieldEncryption(KeyProvider keys) {
        this.keys = keys;
    }

    public String encrypt(String plaintext, String context) {
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keys.dataKey(), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8));
            byte[] sealed = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] stored = ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array();
            return keys.dataKeyId() + ":" + Base64.getEncoder().encodeToString(stored);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    public String decrypt(String stored, String context) {
        int colon = stored.indexOf(':');
        if (colon < 0 || !stored.substring(0, colon).equals(keys.dataKeyId())) {
            throw new IllegalStateException("Value was encrypted with an unknown key");
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(stored.substring(colon + 1));
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keys.dataKey(), new GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES));
            cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8));
            byte[] plain = cipher.doFinal(bytes, IV_BYTES, bytes.length - IV_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Decryption failed: the value was changed or the key is wrong", e);
        }
    }

    public String blindIndex(String value, String context) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(keys.blindIndexKey());
            mac.update(context.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);   // separator, so "ab"+"c" and "a"+"bc" differ
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Blind index failed", e);
        }
    }
}
