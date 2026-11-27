package com.billpay.identity.internal;

import com.billpay.shared.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Security Design, Passwords: at least 10 characters and not on a list of common passwords.
 * The upper limit stops someone sending a huge "password" to make hashing expensive.
 */
@Component
class PasswordPolicy {

    static final int MIN_LENGTH = 10;
    static final int MAX_LENGTH = 128;

    private final Set<String> commonPasswords;

    PasswordPolicy() {
        try (InputStream in = new ClassPathResource("identity/common-passwords.txt").getInputStream()) {
            commonPasswords = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .map(line -> line.toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Throws a VALIDATION_FAILED error on the {@code password} field if the password is weak. */
    void check(String password) {
        if (password.length() < MIN_LENGTH) {
            throw ApiException.invalidField("password", "Use at least " + MIN_LENGTH + " characters.");
        }
        if (password.length() > MAX_LENGTH) {
            throw ApiException.invalidField("password", "Use at most " + MAX_LENGTH + " characters.");
        }
        if (commonPasswords.contains(password.toLowerCase(Locale.ROOT))) {
            throw ApiException.invalidField("password", "This password is too common. Choose another.");
        }
    }
}
