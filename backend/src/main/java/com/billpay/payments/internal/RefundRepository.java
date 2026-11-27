package com.billpay.payments.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for payments.refund and payments.refund_approval. */
@Repository
class RefundRepository {

    record Refund(UUID id, UUID paymentId, BigDecimal amount, String status, String reason, String requestedBy,
            String razorpayRefundId, Instant createdAt) {
    }

    private final JdbcClient jdbc;

    RefundRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One refund per payment: a second request for the same payment keeps the first. */
    boolean insertIfAbsent(UUID id, UUID paymentId, BigDecimal amount, String status, String reason, String requestedBy) {
        return jdbc.sql("""
                INSERT INTO payments.refund (id, payment_id, amount, status, reason, requested_by, idempotency_key)
                VALUES (:id, :paymentId, :amount, :status, :reason, :by, :key)
                ON CONFLICT (payment_id) DO NOTHING
                """)
                .param("id", id).param("paymentId", paymentId).param("amount", amount).param("status", status)
                .param("reason", reason).param("by", requestedBy).param("key", id.toString())
                .update() == 1;
    }

    Optional<Refund> findByPayment(UUID paymentId) {
        return find("payment_id = :v", paymentId);
    }

    Optional<Refund> findByRazorpayId(String razorpayRefundId) {
        return find("razorpay_refund_id = :v", razorpayRefundId);
    }

    Optional<Refund> findById(UUID id) {
        return find("id = :v", id);
    }

    void markCreated(UUID id, String razorpayRefundId) {
        jdbc.sql("UPDATE payments.refund SET status = 'CREATED', razorpay_refund_id = :r, updated_at = now() WHERE id = :id AND status IN ('REQUESTED', 'CREATED')")
                .param("id", id).param("r", razorpayRefundId).update();
    }

    void markStatus(UUID id, String status) {
        jdbc.sql("UPDATE payments.refund SET status = :s, updated_at = now() WHERE id = :id").param("id", id).param("s", status).update();
    }

    /** A failed refund tried again by a supervisor: new requester, reason and status. */
    void reopen(UUID id, String status, String reason, String requestedBy) {
        jdbc.sql("UPDATE payments.refund SET status = :s, reason = :r, requested_by = :by, updated_at = now() WHERE id = :id")
                .param("id", id).param("s", status).param("r", reason).param("by", requestedBy).update();
        jdbc.sql("DELETE FROM payments.refund_approval WHERE refund_id = :id").param("id", id).update();
    }

    void recordApproval(UUID refundId, String approverId, String decision, String reason) {
        jdbc.sql("""
                INSERT INTO payments.refund_approval (id, refund_id, approver_id, decision, reason)
                VALUES (:id, :refund, :approver, :decision, :reason)
                """)
                .param("id", com.billpay.shared.Ids.newId()).param("refund", refundId).param("approver", approverId)
                .param("decision", decision).param("reason", reason)
                .update();
    }

    private Optional<Refund> find(String where, Object value) {
        return jdbc.sql("""
                SELECT id, payment_id, amount, status, reason, requested_by, razorpay_refund_id, created_at
                FROM payments.refund WHERE """ + " " + where)
                .param("v", value)
                .query((rs, n) -> new Refund(rs.getObject("id", UUID.class), rs.getObject("payment_id", UUID.class),
                        rs.getBigDecimal("amount"), rs.getString("status"), rs.getString("reason"), rs.getString("requested_by"),
                        rs.getString("razorpay_refund_id"), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .optional();
    }
}
