package com.billpay.identity.internal;

import com.billpay.identity.Role;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.billpay.shared.Ids;
import java.time.Clock;
import java.util.Locale;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** FR-ID-1: a consumer registers with email and password. Staff accounts are never self-registered. */
@Service
class RegistrationService {

    static final String DEFAULT_LOCALE = "en-IN";

    private final UserRepository users;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    RegistrationService(UserRepository users, PasswordPolicy passwordPolicy, PasswordEncoder passwordEncoder,
            Clock clock) {
        this.users = users;
        this.passwordPolicy = passwordPolicy;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    @Transactional
    UserAccount registerCustomer(String email, String phone, String password) {
        passwordPolicy.check(password);
        String normalisedEmail = email.strip().toLowerCase(Locale.ROOT);

        if (users.findByEmail(normalisedEmail).isPresent()) {
            throw emailTaken();
        }

        UserAccount user = new UserAccount(
                Ids.newId(),
                normalisedEmail,
                phone == null || phone.isBlank() ? null : phone.strip(),
                passwordEncoder.encode(password),   // Argon2id; the password itself is never stored
                Role.CUSTOMER,                      // self-registration only ever creates customers
                UserAccount.Status.ACTIVE,
                DEFAULT_LOCALE,
                0,
                clock.instant());
        try {
            users.insert(user);
        } catch (DuplicateKeyException race) {
            // Two sign-ups with the same email at the same moment: the unique index decides.
            throw emailTaken();
        }
        return users.findById(user.id()).orElseThrow();
    }

    private static ApiException emailTaken() {
        return new ApiException(ErrorCode.EMAIL_ALREADY_REGISTERED,
                "An account with this email already exists. Sign in instead.");
    }
}
