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
 * registered. {@link LoginProtection} limits how often anyone can try.
 */
@Service
class LoginService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final LoginProtection protection;
    /** A real hash of a random value, checked when the email is unknown so timing stays equal. */
    private final String dummyHash;

    LoginService(UserRepository users, PasswordEncoder passwordEncoder, LoginProtection protection) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.protection = protection;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    UserAccount authenticate(String email, String password, String clientIp) {
        protection.checkIpAddress(clientIp);   // 429 if this address tried too often
        protection.checkNotLocked(email);       // 423 if this account is locked

        Optional<UserAccount> found = users.findByEmail(email.strip());
        boolean passwordMatches;
        if (found.isPresent()) {
            passwordMatches = passwordEncoder.matches(password, found.get().passwordHash());
        } else {
            passwordEncoder.matches(password, dummyHash);   // spend the same time as a real check
            passwordMatches = false;
        }

        if (!passwordMatches || found.get().status() == UserAccount.Status.DEACTIVATED) {
            protection.recordFailure(email);    // may lock the account: 423 on the attempt that locks it
            throw invalidCredentials();
        }
        UserAccount user = found.get();
        protection.recordSuccess(email);

        // Status is revealed only after the right password, so it leaks nothing to a guesser.
        if (user.status() == UserAccount.Status.LOCKED) {
            throw new ApiException(ErrorCode.ACCOUNT_LOCKED, "This account is locked. Contact support.");
        }
        return user;
    }

    private static ApiException invalidCredentials() {
        return new ApiException(ErrorCode.INVALID_CREDENTIALS, "The email or password is wrong.");
    }
}
