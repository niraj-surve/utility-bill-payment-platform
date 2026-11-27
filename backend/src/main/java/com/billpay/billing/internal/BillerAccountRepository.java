package com.billpay.billing.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for billing.biller_account. Every read is scoped to the owner (FR-ID-4). */
@Repository
class BillerAccountRepository {

    record BillerAccount(UUID id, UUID userId, UUID billerId, String consumerNumberEnc, String nickname,
            Instant createdAt) {
    }

    private static final String COLUMNS = "id, user_id, biller_id, consumer_number_enc, nickname, created_at";

    private final JdbcClient jdbc;

    BillerAccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID id, UUID userId, UUID billerId, String consumerNumberEnc, String consumerNumberHash,
            String nickname) {
        jdbc.sql("""
                INSERT INTO billing.biller_account
                    (id, user_id, biller_id, consumer_number_enc, consumer_number_hash, nickname)
                VALUES (:id, :userId, :billerId, :enc, :hash, :nickname)
                """)
                .param("id", id)
                .param("userId", userId)
                .param("billerId", billerId)
                .param("enc", consumerNumberEnc)
                .param("hash", consumerNumberHash)
                .param("nickname", nickname)
                .update();
    }

    /** FR-BL-3: found through the blind index, without decrypting anything. */
    boolean exists(UUID userId, UUID billerId, String consumerNumberHash) {
        return jdbc.sql("""
                SELECT count(*) FROM billing.biller_account
                WHERE user_id = :userId AND biller_id = :billerId AND consumer_number_hash = :hash
                """)
                .param("userId", userId).param("billerId", billerId).param("hash", consumerNumberHash)
                .query(Long.class).single() > 0;
    }

    List<BillerAccount> findByUser(UUID userId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM billing.biller_account WHERE user_id = :userId ORDER BY created_at")
                .param("userId", userId)
                .query(BillerAccountRepository::map)
                .list();
    }

    /** Empty both when the account does not exist and when it belongs to someone else. */
    Optional<BillerAccount> findOwned(UUID id, UUID userId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM billing.biller_account WHERE id = :id AND user_id = :userId")
                .param("id", id).param("userId", userId)
                .query(BillerAccountRepository::map)
                .optional();
    }

    private static BillerAccount map(ResultSet rs, int rowNum) throws SQLException {
        return new BillerAccount(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getObject("biller_id", UUID.class),
                rs.getString("consumer_number_enc"),
                rs.getString("nickname"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
