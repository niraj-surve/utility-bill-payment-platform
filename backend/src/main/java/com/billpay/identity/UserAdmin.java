package com.billpay.identity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Supervisor actions on accounts: staff and biller users are created here, never self-registered. */
public interface UserAdmin {

    record UserView(UUID id, String email, Role role, String status, UUID billerId, Instant createdAt) {
    }

    List<UserView> search(String emailContains, Role role, int limit);

    /** Creates an OPERATOR, SUPERVISOR or BILLER_USER (who must be linked to a biller). */
    UserView create(String email, Role role, UUID billerId, String initialPassword, String actorId, String ip);

    /**
     * ACTIVE, LOCKED or DEACTIVATED. Deactivation is final: financial records stay, the phone is
     * removed, the email is replaced by a fingerprint and every session ends (Security Design).
     */
    UserView setStatus(UUID userId, String status, String actorId, String ip);
}
