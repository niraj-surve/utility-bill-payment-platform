package com.billpay.billing.internal;

import com.billpay.shared.FieldEncryption;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Everything about handling consumer numbers safely in one place (ADR-015): normalise, encrypt,
 * make the blind index, decrypt, and mask for display.
 */
@Component
class ConsumerNumbers {

    /** Bound into the encryption, so the ciphertext only decrypts as a consumer number. */
    static final String CONTEXT = "billing.consumer_number";

    private final FieldEncryption encryption;

    ConsumerNumbers(FieldEncryption encryption) {
        this.encryption = encryption;
    }

    /** "1000 0000 01" and "1000000001" are the same number: strip spaces and dashes, upper-case. */
    static String normalise(String raw) {
        return raw.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    String encrypt(String number) {
        return encryption.encrypt(number, CONTEXT);
    }

    String decrypt(String stored) {
        return encryption.decrypt(stored, CONTEXT);
    }

    String hash(String number) {
        return encryption.blindIndex(number, CONTEXT);
    }

    /** Only the last four characters are ever shown: "••••0001". */
    static String mask(String number) {
        return "••••" + number.substring(Math.max(0, number.length() - 4));
    }
}
