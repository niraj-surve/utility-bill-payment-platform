package com.billpay.identity.internal;

import com.billpay.identity.Role;
import java.time.Instant;
import java.util.UUID;

/** What the API shows about a user. Never includes the password hash. */
record UserProfile(UUID id, String email, String phone, Role role, String locale, Instant createdAt) {

    static UserProfile of(UserAccount user) {
        return new UserProfile(user.id(), user.email(), user.phone(), user.role(), user.locale(), user.createdAt());
    }
}
