package com.billpay.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;

/** ADR-015: what a database leak would and would not reveal. Plain unit tests, no Spring. */
class FieldEncryptionTests {

    static final String CONTEXT = "billing.consumer_number";

    final FieldEncryption encryption = new FieldEncryption(keys("k1"));

    @Test
    void encryptsAndDecrypts() {
        String stored = encryption.encrypt("1000000001", CONTEXT);

        assertThat(stored).startsWith("k1:").doesNotContain("1000000001");
        assertThat(encryption.decrypt(stored, CONTEXT)).isEqualTo("1000000001");
    }

    @Test
    void theSameValueEncryptsDifferentlyEachTime() {
        // Otherwise someone could spot two customers with the same number just by comparing rows.
        assertThat(encryption.encrypt("1000000001", CONTEXT)).isNotEqualTo(encryption.encrypt("1000000001", CONTEXT));
    }

    @Test
    void aChangedValueIsDetected() {
        String stored = encryption.encrypt("1000000001", CONTEXT);
        byte[] bytes = Base64.getDecoder().decode(stored.substring(3));
        bytes[bytes.length - 1] ^= 1;   // flip one bit
        String tampered = "k1:" + Base64.getEncoder().encodeToString(bytes);

        assertThatThrownBy(() -> encryption.decrypt(tampered, CONTEXT)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aValueCopiedToAnotherColumnDoesNotDecrypt() {
        String stored = encryption.encrypt("1000000001", CONTEXT);

        assertThatThrownBy(() -> encryption.decrypt(stored, "notifications.phone"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anotherKeyCannotDecrypt() {
        String stored = encryption.encrypt("1000000001", CONTEXT);

        assertThatThrownBy(() -> new FieldEncryption(keys("k1")).decrypt(stored, CONTEXT))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void blindIndexIsStableAndRevealsNothing() {
        String index = encryption.blindIndex("1000000001", CONTEXT);

        assertThat(encryption.blindIndex("1000000001", CONTEXT)).isEqualTo(index);   // findable
        assertThat(encryption.blindIndex("1000000002", CONTEXT)).isNotEqualTo(index);
        assertThat(index).hasSize(64).doesNotContain("1000000001");
        // With another key the index is different, so it cannot be rebuilt without our key.
        assertThat(new FieldEncryption(keys("k1")).blindIndex("1000000001", CONTEXT)).isNotEqualTo(index);
    }

    private static FieldEncryption.KeyProvider keys(String keyId) {
        SecretKey data = generate("AES");
        SecretKey index = generate("HmacSHA256");
        return new FieldEncryption.KeyProvider() {
            public String dataKeyId() { return keyId; }
            public SecretKey dataKey() { return data; }
            public SecretKey blindIndexKey() { return index; }
        };
    }

    private static SecretKey generate(String algorithm) {
        try {
            KeyGenerator generator = KeyGenerator.getInstance(algorithm);
            generator.init(256);
            return generator.generateKey();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
