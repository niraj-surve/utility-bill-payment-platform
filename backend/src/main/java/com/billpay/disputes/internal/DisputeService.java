package com.billpay.disputes.internal;

import com.billpay.audit.Audit;
import com.billpay.payments.PaymentQueries;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.billpay.shared.Ids;
import com.billpay.shared.Outbox;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Disputes (FR-OP-9): who may see and do what is decided here from the caller's signed token.
 * A customer sees only disputes on their payments, a biller user only those for their biller, and
 * neither ever sees INTERNAL comments. Every step writes a dispute event and an audit row.
 */
@Service
class DisputeService {

    record Caller(UUID userId, String role, UUID billerId, String ip) {

        boolean staff() {
            return role.equals("OPERATOR") || role.equals("SUPERVISOR");
        }
    }

    record Comment(UUID id, UUID authorId, String authorRole, String body, String visibility, Instant createdAt) {
    }

    record Dispute(UUID id, UUID paymentId, UUID userId, UUID billerId, String raisedByRole, String status, String reason,
            String description, String resolution, Instant createdAt, Instant updatedAt, List<Comment> comments) {
    }

    private static final String COLUMNS =
            "id, payment_id, user_id, biller_id, raised_by_role, status, reason, description, resolution, created_at, updated_at";

    private final JdbcClient jdbc;
    private final PaymentQueries payments;
    private final Outbox outbox;
    private final Audit audit;
    private final TransactionTemplate transaction;

    DisputeService(JdbcClient jdbc, PaymentQueries payments, Outbox outbox, Audit audit, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.payments = payments;
        this.outbox = outbox;
        this.audit = audit;
        this.transaction = transaction;
    }

    Dispute raise(Caller caller, UUID paymentId, String reason, String description, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.length() < 8 || idempotencyKey.length() > 64) {
            throw new ApiException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED, "Send an Idempotency-Key header of 8 to 64 characters.");
        }
        var repeat = jdbc.sql("SELECT id FROM disputes.dispute WHERE opened_by = :u AND idempotency_key = :k")
                .param("u", caller.userId()).param("k", idempotencyKey).query(UUID.class).optional();
        if (repeat.isPresent()) {
            return get(caller, repeat.get());
        }
        PaymentQueries.Summary payment = payments.detail(paymentId).map(PaymentQueries.Detail::payment)
                .filter(p -> caller.role().equals("CUSTOMER") ? p.userId().equals(caller.userId()) : p.billerId().equals(caller.billerId()))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such payment."));
        UUID id = Ids.newId();
        try {
            transaction.executeWithoutResult(status -> {
                jdbc.sql("""
                        INSERT INTO disputes.dispute (id, payment_id, user_id, biller_id, opened_by, raised_by_role, reason, description, idempotency_key)
                        VALUES (:id, :payment, :user, :biller, :by, :role, :reason, :description, :key)
                        """)
                        .param("id", id).param("payment", paymentId).param("user", payment.userId()).param("biller", payment.billerId())
                        .param("by", caller.userId()).param("role", caller.role()).param("reason", reason).param("description", description)
                        .param("key", idempotencyKey).update();
                event(id, "DisputeRaised", Map.of("raised_by_role", caller.role(), "reason", reason));
                audit.record(actor(caller), "DISPUTE_RAISED", "DISPUTE", id.toString(), Map.of("payment_id", paymentId.toString(), "reason", reason));
            });
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.DISPUTE_ALREADY_OPEN, "There is already an open dispute for this payment.");
        }
        return get(caller, id);
    }

    List<Dispute> list(Caller caller, String status) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM disputes.dispute
                WHERE (CAST(:status AS text) IS NULL OR status = :status)
                  AND (:staff OR (CAST(:user AS uuid) IS NOT NULL AND user_id = :user)
                              OR (CAST(:biller AS uuid) IS NOT NULL AND biller_id = :biller))
                ORDER BY created_at DESC LIMIT 200
                """)
                .param("status", status).param("staff", caller.staff())
                .param("user", caller.role().equals("CUSTOMER") ? caller.userId() : null)
                .param("biller", caller.role().equals("BILLER_USER") ? caller.billerId() : null)
                .query((rs, n) -> map(rs, List.of()))
                .list();
    }

    /** Someone else's dispute gets the same 404 as a missing one. */
    Dispute get(Caller caller, UUID id) {
        Dispute dispute = jdbc.sql("SELECT " + COLUMNS + " FROM disputes.dispute WHERE id = :id").param("id", id)
                .query((rs, n) -> map(rs, List.of())).optional()
                .filter(d -> caller.staff() || (caller.role().equals("CUSTOMER") && d.userId().equals(caller.userId()))
                        || (caller.role().equals("BILLER_USER") && d.billerId().equals(caller.billerId())))
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such dispute."));
        List<Comment> comments = jdbc.sql("""
                SELECT id, author_id, author_role, body, visibility, created_at FROM disputes.dispute_comment
                WHERE dispute_id = :id AND (:staff OR visibility = 'SHARED') ORDER BY created_at, id
                """)
                .param("id", id).param("staff", caller.staff())
                .query((rs, n) -> new Comment(rs.getObject("id", UUID.class), rs.getObject("author_id", UUID.class),
                        rs.getString("author_role"), rs.getString("body"), rs.getString("visibility"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
        return new Dispute(dispute.id(), dispute.paymentId(), dispute.userId(), dispute.billerId(), dispute.raisedByRole(),
                dispute.status(), dispute.reason(), dispute.description(), dispute.resolution(), dispute.createdAt(),
                dispute.updatedAt(), comments);
    }

    Dispute comment(Caller caller, UUID id, String body, String visibility) {
        Dispute dispute = get(caller, id);
        if (dispute.status().equals("RESOLVED") || dispute.status().equals("REJECTED")) {
            throw new ApiException(ErrorCode.STATE_CONFLICT, "This dispute is closed.");
        }
        String effective = caller.staff() && "INTERNAL".equals(visibility) ? "INTERNAL" : "SHARED";
        transaction.executeWithoutResult(status -> {
            jdbc.sql("""
                    INSERT INTO disputes.dispute_comment (id, dispute_id, author_id, author_role, body, visibility)
                    VALUES (:cid, :id, :author, :role, :body, :visibility)
                    """).param("cid", Ids.newId()).param("id", id).param("author", caller.userId()).param("role", caller.role())
                    .param("body", body).param("visibility", effective).update();
            if (caller.staff() && dispute.status().equals("OPEN")) {
                jdbc.sql("UPDATE disputes.dispute SET status = 'INVESTIGATING', updated_at = now() WHERE id = :id").param("id", id).update();
            }
            if (effective.equals("SHARED")) {
                event(id, "DisputeCommented", Map.of("author_role", caller.role()));
            }
            audit.record(actor(caller), "DISPUTE_COMMENTED", "DISPUTE", id.toString(), Map.of("visibility", effective));
        });
        return get(caller, id);
    }

    Dispute resolve(Caller caller, UUID id, String newStatus, String resolution) {
        if (!caller.staff()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Only staff resolve disputes.");
        }
        if (!newStatus.equals("RESOLVED") && !newStatus.equals("REJECTED")) {
            throw ApiException.invalidField("status", "Use RESOLVED or REJECTED.");
        }
        if (resolution == null || resolution.isBlank()) {
            throw ApiException.invalidField("resolution", "A resolution needs a reason.");
        }
        Dispute dispute = get(caller, id);
        if (dispute.status().equals("RESOLVED") || dispute.status().equals("REJECTED")) {
            throw new ApiException(ErrorCode.STATE_CONFLICT, "This dispute is already closed.");
        }
        transaction.executeWithoutResult(status -> {
            jdbc.sql("""
                    UPDATE disputes.dispute SET status = :s, resolution = :r, resolved_by = :by, updated_at = now() WHERE id = :id
                    """).param("s", newStatus).param("r", resolution).param("by", caller.userId()).param("id", id).update();
            event(id, "DisputeResolved", Map.of("status", newStatus, "resolution", resolution));
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("before", dispute.status());
            detail.put("after", newStatus);
            detail.put("resolution", resolution);
            audit.record(actor(caller), "DISPUTE_RESOLVED", "DISPUTE", id.toString(), detail);
        });
        return get(caller, id);
    }

    List<Dispute> open() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM disputes.dispute WHERE status IN ('OPEN', 'INVESTIGATING') ORDER BY created_at LIMIT 200")
                .query((rs, n) -> map(rs, List.of())).list();
    }

    private void event(UUID disputeId, String type, Map<String, Object> extra) {
        Dispute d = jdbc.sql("SELECT " + COLUMNS + " FROM disputes.dispute WHERE id = :id").param("id", disputeId)
                .query((rs, n) -> map(rs, List.of())).single();
        Map<String, Object> payload = new LinkedHashMap<>(extra);
        payload.put("dispute_id", d.id().toString());
        payload.put("payment_id", d.paymentId().toString());
        payload.put("user_id", d.userId().toString());
        payload.put("biller_id", d.billerId().toString());
        payload.put("status", d.status());
        outbox.append(Outbox.DISPUTE_EVENTS, d.paymentId(), type, payload);
    }

    private static Audit.Actor actor(Caller caller) {
        return new Audit.Actor(caller.userId().toString(), caller.role(), caller.ip());
    }

    private static Dispute map(ResultSet rs, List<Comment> comments) throws SQLException {
        return new Dispute(rs.getObject("id", UUID.class), rs.getObject("payment_id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getObject("biller_id", UUID.class), rs.getString("raised_by_role"), rs.getString("status"), rs.getString("reason"),
                rs.getString("description"), rs.getString("resolution"), rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(), comments);
    }
}
