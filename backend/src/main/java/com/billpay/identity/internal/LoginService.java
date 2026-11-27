package com.billpay.identity.internal;

import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Checks an email and password. Every failure looks the same to the caller (Security Design T2):
 * an unknown email and a wrong password both return INVALID_CREDENTIALS, and both take as long
 * as one Argon2id check, so neither the message nor the timing reveals whether an email is
 * registered.
 */
@Service
class LoginService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    /** A real hash of a random value, checked when the email is unknown so timing stays equal. */
    private final String dummyHash;

    LoginService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    UserAccount authenticate(String email, String password) {
        Optional<UserAccount> found = users.findByEmail(email.strip());
        if (found.isEmpty()) {
            passwordEncoder.matches(password, dummyHash);
            throw invalidCredentials();
        }
        UserAccount user = found.get();
        if (!passwordEncoder.matches(password, user.passwordHash())) {
            throw invalidCredentials();
        }
        // Status is revealed only after the right password, so it leaks nothing to a guesser.
        return switch (user.status()) {
            case ACTIVE -> user;
            case LOCKED -> throw new ApiException(ErrorCode.ACCOUNT_LOCKED,
                    "This account is locked. Contact support.");
            case DEACTIVATED -> throw invalidCredentials();
        };
    }

    private static ApiException invalidCredentials() {
        return new ApiException(ErrorCode.INVALID_CREDENTIALS, "The email or password is wrong.");
    }
}
