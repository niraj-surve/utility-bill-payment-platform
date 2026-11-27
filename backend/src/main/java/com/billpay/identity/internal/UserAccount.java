package com.billpay.identity.internal;

import com.billpay.identity.Role;
import java.time.Instant;
import java.util.UUID;

/** One row of identity.app_user. */
record UserAccount(
        UUID id,
        String email,
        String phone,
        String passwordHash,
        Role role,
        Status status,
        String locale,
        long version,
        Instant createdAt) {

    enum Status { ACTIVE, LOCKED, DEACTIVATED }
}
