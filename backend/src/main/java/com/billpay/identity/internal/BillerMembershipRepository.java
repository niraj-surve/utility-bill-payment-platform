package com.billpay.identity.internal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for identity.biller_user: which biller a biller-portal login belongs to. */
@Repository
class BillerMembershipRepository {

    private final JdbcClient jdbc;

    BillerMembershipRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<UUID> billerIdOf(UUID userId) {
        return jdbc.sql("SELECT biller_id FROM identity.biller_user WHERE user_id = :userId")
                .param("userId", userId)
                .query(UUID.class)
                .optional();
    }
}
