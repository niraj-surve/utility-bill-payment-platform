package com.billpay.payments.internal;

import com.billpay.payments.PaymentState;
import com.billpay.shared.Ids;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for payments.payment and payments.payment_state_history. */
@Repository
class PaymentRepository {

    record Payment(UUID id, UUID userId, UUID billId, UUID billerId, BigDecimal amount, BigDecimal fee,
            PaymentState state, String idempotencyKey, String requestHash, Instant stateEnteredAt, long version,
            Instant createdAt) {

        BigDecimal total() {
            return amount.add(fee);
        }
    }

    record HistoryEntry(PaymentState fromState, PaymentState toState, String reason, String actor, Instant at) {
    }

    private static final String COLUMNS = """
            id, user_id, bill_id, biller_id, amount, fee, state, idempotency_key, request_hash,
            state_entered_at, version, created_at""";

    private final JdbcClient jdbc;

    PaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(Payment p) {
        jdbc.sql("""
                INSERT INTO payments.payment (id, user_id, bill_id, biller_id, amount, fee, state,
                                              idempotency_key, request_hash, state_entered_at)
                VALUES (:id, :userId, :billId, :billerId, :amount, :fee, :state, :key, :hash, :at)
                """)
                .param("id", p.id()).param("userId", p.userId()).param("billId", p.billId())
                .param("billerId", p.billerId()).param("amount", p.amount()).param("fee", p.fee())
                .param("state", p.state().name()).param("key", p.idempotencyKey()).param("hash", p.requestHash())
                .param("at", utc(p.stateEnteredAt()))
                .update();
    }

    Optional<Payment> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments.payment WHERE id = :id")
                .param("id", id).query(PaymentRepository::map).optional();
    }

    Optional<Payment> findOwned(UUID id, UUID userId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments.payment WHERE id = :id AND user_id = :userId")
                .param("id", id).param("userId", userId).query(PaymentRepository::map).optional();
    }

    Optional<Payment> findByIdempotencyKey(UUID userId, String key) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments.payment WHERE user_id = :userId AND idempotency_key = :key")
                .param("userId", userId).param("key", key).query(PaymentRepository::map).optional();
    }

    /** The live (not FAILED or REFUNDED) payment for a bill, if any. */
    Optional<Payment> findLiveForBill(UUID billId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments.payment WHERE bill_id = :billId AND state NOT IN ('FAILED', 'REFUNDED')")
                .param("billId", billId).query(PaymentRepository::map).optional();
    }

    /** Total of today's payments that are not FAILED, for the ₹1,00,000 daily limit. */
    BigDecimal totalSince(UUID userId, Instant since) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(amount), 0) FROM payments.payment
                WHERE user_id = :userId AND created_at >= :since AND state <> 'FAILED'
                """)
                .param("userId", userId).param("since", utc(since)).query(BigDecimal.class).single();
    }

    /**
     * Moves the payment only if nobody changed it since we read it: the WHERE clause checks the
     * version (optimistic locking). Returns false when another process got there first.
     */
    boolean updateState(UUID id, long expectedVersion, PaymentState from, PaymentState to, Instant at) {
        return jdbc.sql("""
                UPDATE payments.payment
                SET state = :to, state_entered_at = :at, updated_at = :at, version = version + 1
                WHERE id = :id AND version = :version AND state = :from
                """)
                .param("id", id).param("version", expectedVersion).param("from", from.name())
                .param("to", to.name()).param("at", utc(at))
                .update() == 1;
    }

    void insertHistory(UUID paymentId, PaymentState from, PaymentState to, String reason, String actor, Instant at) {
        jdbc.sql("""
                INSERT INTO payments.payment_state_history (id, payment_id, from_state, to_state, reason, actor, created_at)
                VALUES (:id, :paymentId, :from, :to, :reason, :actor, :at)
                """)
                .param("id", Ids.newId()).param("paymentId", paymentId)
                .param("from", from == null ? null : from.name()).param("to", to.name())
                .param("reason", reason).param("actor", actor).param("at", utc(at))
                .update();
    }

    List<HistoryEntry> history(UUID paymentId) {
        return jdbc.sql("""
                SELECT from_state, to_state, reason, actor, created_at FROM payments.payment_state_history
                WHERE payment_id = :id ORDER BY created_at, id
                """)
                .param("id", paymentId)
                .query((rs, n) -> new HistoryEntry(
                        rs.getString("from_state") == null ? null : PaymentState.valueOf(rs.getString("from_state")),
                        PaymentState.valueOf(rs.getString("to_state")),
                        rs.getString("reason"), rs.getString("actor"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /** A page of a customer's payments, newest first; the cursor is the last row's (created_at, id). */
    List<Payment> page(UUID userId, PaymentState state, Instant from, Instant to, UUID billerId,
            Instant cursorAt, UUID cursorId, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM payments.payment
                WHERE user_id = :userId
                  AND (CAST(:state AS text) IS NULL OR state = :state)
                  AND (CAST(:from AS timestamptz) IS NULL OR created_at >= :from)
                  AND (CAST(:to AS timestamptz) IS NULL OR created_at < :to)
                  AND (CAST(:billerId AS uuid) IS NULL OR biller_id = :billerId)
                  AND (CAST(:cursorAt AS timestamptz) IS NULL OR (created_at, id) < (:cursorAt, :cursorId))
                ORDER BY created_at DESC, id DESC
                LIMIT :limit
                """)
                .param("userId", userId)
                .param("state", state == null ? null : state.name())
                .param("from", from == null ? null : utc(from))
                .param("to", to == null ? null : utc(to))
                .param("billerId", billerId)
                .param("cursorAt", cursorAt == null ? null : utc(cursorAt))
                .param("cursorId", cursorId)
                .param("limit", limit)
                .query(PaymentRepository::map)
                .list();
    }

    private static Payment map(ResultSet rs, int rowNum) throws SQLException {
        return new Payment(
                rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getObject("bill_id", UUID.class), rs.getObject("biller_id", UUID.class),
                rs.getBigDecimal("amount"), rs.getBigDecimal("fee"),
                PaymentState.valueOf(rs.getString("state")),
                rs.getString("idempotency_key"), rs.getString("request_hash"),
                rs.getObject("state_entered_at", OffsetDateTime.class).toInstant(),
                rs.getLong("version"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
