package com.billpay.identity;

import java.util.Optional;
import java.util.UUID;

/**
 * The identity module's public API for other modules that need to reach a user (notifications).
 * Contact details are looked up at the moment they are needed and never copied elsewhere.
 */
public interface UserDirectory {

    record Contact(String email, String locale, boolean active) {
    }

    Optional<Contact> contact(UUID userId);

    /** For operators searching by a customer's email. */
    Optional<UUID> findIdByEmail(String email);
}
