package com.billpay.payments.internal;

import com.billpay.audit.Audit;
import com.billpay.payments.PaymentOperations;
import com.billpay.payments.PaymentQueries;
import com.billpay.payments.PaymentState;
import com.billpay.scheduler.Jobs;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.billpay.shared.Ids;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The back office's view of payments and its actions on them (Back-office API). Rules enforced here
 * and, where it matters most, by the database too:
 * <ul>
 *   <li>a refund above ₹5,000 waits for a second, different operator (four-eyes);</li>
 *   <li>only a supervisor leaves MANUAL_REVIEW, and only by confirming or refunding;</li>
 *   <li>no manual refund while the biller may hold the money (BILLER_UNKNOWN): that could pay twice;</li>
 *   <li>every action is audited, in the same transaction as the action.</li>
 * </ul>
 */
@Service
class PaymentBackOffice implements PaymentQueries, PaymentOperations {

    static final BigDecimal APPROVAL_THRESHOLD = new BigDecimal("5000.00");

    private static final String SUMMARY_COLUMNS = "id, user_id, biller_id, bill_id, state, amount, fee, created_at, state_entered_at";

    private final JdbcClient jdbc;
    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final PaymentStateMachine machine;
    private final PaymentCompletion completion;
    private final Jobs jobs;
    private final Audit audit;
    private final TransactionTemplate transaction;
    private final Clock clock;

    PaymentBackOffice(JdbcClient jdbc, PaymentRepository payments, RefundRepository refunds, PaymentStateMachine machine,
            PaymentCompletion completion, Jobs jobs, Audit audit, TransactionTemplate transaction, Clock clock) {
        this.jdbc = jdbc;
        this.payments = payments;
        this.refunds = refunds;
        this.machine = machine;
        this.completion = completion;
        this.jobs = jobs;
        this.audit = audit;
        this.transaction = transaction;
        this.clock = clock;
    }

    // ----- Queries -----

    @Override
    public List<ReconciliationView> forReconciliation(java.time.LocalDate day) {
        return jdbc.sql("""
                SELECT p.id, p.biller_id, p.state, p.amount, p.amount + p.fee AS total, o.status AS order_status, o.amount_paise
                FROM payments.payment p
                LEFT JOIN LATERAL (SELECT status, amount_paise FROM payments.gateway_order g WHERE g.payment_id = p.id
                                   ORDER BY created_at DESC LIMIT 1) o ON true
                WHERE p.created_at >= :from AND p.created_at < :to
                ORDER BY p.created_at
                """)
                .param("from", day.atStartOfDay(PaymentRules.INDIA).toOffsetDateTime())
                .param("to", day.plusDays(1).atStartOfDay(PaymentRules.INDIA).toOffsetDateTime())
                .query((rs, n) -> new ReconciliationView(rs.getObject("id", UUID.class), rs.getObject("biller_id", UUID.class),
                        PaymentState.valueOf(rs.getString("state")), rs.getBigDecimal("amount"), rs.getBigDecimal("total"),
                        rs.getString("order_status"), (Long) rs.getObject("amount_paise")))
                .list();
    }

    @Override
    public List<Summary> search(Filter f) {
        return jdbc.sql("SELECT " + SUMMARY_COLUMNS + """
                 FROM payments.payment
                WHERE (CAST(:state AS text) IS NULL OR state = :state)
                  AND (CAST(:userId AS uuid) IS NULL OR user_id = :userId)
                  AND (CAST(:billerId AS uuid) IS NULL OR biller_id = :billerId)
                  AND (CAST(:from AS timestamptz) IS NULL OR created_at >= :from)
                  AND (CAST(:to AS timestamptz) IS NULL OR created_at < :to)
                  AND (CAST(:min AS numeric) IS NULL OR amount >= :min)
                  AND (CAST(:max AS numeric) IS NULL OR amount <= :max)
                ORDER BY created_at DESC LIMIT :limit
                """)
                .param("state", f.state() == null ? null : f.state().name())
                .param("userId", f.userId()).param("billerId", f.billerId())
                .param("from", f.from() == null ? null : f.from().atStartOfDay(PaymentRules.INDIA).toOffsetDateTime())
                .param("to", f.to() == null ? null : f.to().plusDays(1).atStartOfDay(PaymentRules.INDIA).toOffsetDateTime())
                .param("min", f.amountMin()).param("max", f.amountMax())
                .param("limit", Math.clamp(f.limit(), 1, 200))
                .query(PaymentBackOffice::summary)
                .list();
    }

    @Override
    public Optional<Detail> detail(UUID paymentId) {
        Optional<Summary> summary = jdbc.sql("SELECT " + SUMMARY_COLUMNS + " FROM payments.payment WHERE id = :id")
                .param("id", paymentId).query(PaymentBackOffice::summary).optional();
        return summary.map(s -> {
            List<TimelineEntry> timeline = payments.history(paymentId).stream()
                    .map(h -> new TimelineEntry(h.fromState(), h.toState(), h.reason(), h.actor(), h.at())).toList();
            var order = jdbc.sql("SELECT razorpay_order_id, razorpay_payment_id FROM payments.gateway_order WHERE payment_id = :id ORDER BY created_at DESC LIMIT 1")
                    .param("id", paymentId).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).optional();
            List<GatewayEvent> events = order.map(o -> jdbc.sql("""
                    SELECT event_id, type, outcome, received_at, processed_at FROM payments.gateway_event
                    WHERE order_id = :order ORDER BY received_at
                    """).param("order", o[0])
                    .query((rs, n) -> new GatewayEvent(rs.getString("event_id"), rs.getString("type"), rs.getString("outcome"),
                            instant(rs, "received_at"), instant(rs, "processed_at")))
                    .list()).orElse(List.of());
            Optional<Refund> refund = refunds.findByPayment(paymentId).map(r -> new Refund(r.id(), r.amount(), r.status(),
                    r.reason(), r.requestedBy(), r.razorpayRefundId(), r.createdAt()));
            Optional<String> receipt = jdbc.sql("SELECT receipt_number FROM payments.receipt WHERE payment_id = :id")
                    .param("id", paymentId).query(String.class).optional();
            return new Detail(s, timeline, order.map(o -> o[0]).orElse(null), order.map(o -> o[1]).orElse(null), events, refund, receipt);
        });
    }

    @Override
    public List<Summary> needingAttention() {
        return jdbc.sql("SELECT " + SUMMARY_COLUMNS + """
                 FROM payments.payment
                WHERE state = 'MANUAL_REVIEW'
                   OR (state = 'BILLER_UNKNOWN' AND state_entered_at < now() - interval '15 minutes')
                   OR (state NOT IN ('COMPLETED', 'REFUNDED', 'FAILED') AND state_entered_at < now() - interval '1 hour')
                ORDER BY state_entered_at LIMIT 200
                """)
                .query(PaymentBackOffice::summary).list();
    }

    @Override
    public List<Refund> refundsAwaitingApproval() {
        return jdbc.sql("""
                SELECT id, amount, status, reason, requested_by, razorpay_refund_id, created_at FROM payments.refund
                WHERE status = 'AWAITING_APPROVAL' ORDER BY created_at
                """)
                .query((rs, n) -> new Refund(rs.getObject("id", UUID.class), rs.getBigDecimal("amount"), rs.getString("status"),
                        rs.getString("reason"), rs.getString("requested_by"), rs.getString("razorpay_refund_id"), instant(rs, "created_at")))
                .list();
    }

    @Override
    public Map<PaymentState, Long> countsByState() {
        Map<PaymentState, Long> counts = new EnumMap<>(PaymentState.class);
        for (PaymentState s : PaymentState.values()) {
            counts.put(s, 0L);
        }
        jdbc.sql("SELECT state, count(*) AS n FROM payments.payment GROUP BY state")
                .query((rs, n) -> Map.entry(PaymentState.valueOf(rs.getString("state")), rs.getLong("n")))
                .list().forEach(e -> counts.put(e.getKey(), e.getValue()));
        return counts;
    }

    @Override
    public double successRateLast24h() {
        Map<String, Object> row = jdbc.sql("""
                SELECT count(*) FILTER (WHERE state = 'COMPLETED') AS ok,
                       count(*) FILTER (WHERE state IN ('COMPLETED', 'FAILED', 'REFUNDED')) AS done
                FROM payments.payment WHERE state_entered_at > now() - interval '24 hours'
                """).query().singleRow();
        long done = ((Number) row.get("done")).longValue();
        return done == 0 ? 1.0 : ((Number) row.get("ok")).doubleValue() / done;
    }

    // ----- Operations -----

    @Override
    public void recheck(UUID paymentId, Actor actor) {
        PaymentRepository.Payment p = payments.findById(paymentId).orElseThrow(PaymentBackOffice::notFound);
        String key = switch (p.state()) {
            case BILLER_UNKNOWN -> "biller-status:" + paymentId;
            case GATEWAY_PAID -> "biller-pay:" + paymentId;
            default -> throw new ApiException(ErrorCode.STATE_CONFLICT, "Only payments waiting for the biller can be rechecked.");
        };
        transaction.executeWithoutResult(status -> {
            jobs.runNow(key);
            audit.record(auditActor(actor), "PAYMENT_RECHECK_REQUESTED", "PAYMENT", paymentId.toString(), Map.of("state", p.state().name()));
        });
    }

    @Override
    public RefundRequest requestRefund(UUID paymentId, Actor actor, String reason) {
        PaymentRepository.Payment p = payments.findById(paymentId).orElseThrow(PaymentBackOffice::notFound);
        if (p.state() != PaymentState.GATEWAY_PAID) {
            throw new ApiException(ErrorCode.PAYMENT_NOT_REFUNDABLE, p.state() == PaymentState.BILLER_UNKNOWN
                    ? "The biller may already hold this money. Recheck with the biller instead of refunding."
                    : "Only a payment the biller has not been paid for can be refunded here; use a supervisor resolution for payments under review.");
        }
        return startRefund(p, actor, reason, PaymentState.GATEWAY_PAID);
    }

    @Override
    public void decideRefund(UUID refundId, Actor actor, RefundDecision decision, String note) {
        RefundRepository.Refund refund = refunds.findById(refundId).orElseThrow(PaymentBackOffice::notFound);
        if (!"AWAITING_APPROVAL".equals(refund.status())) {
            throw new ApiException(ErrorCode.STATE_CONFLICT, "This refund is not waiting for approval.");
        }
        if (refund.requestedBy().equals(actor.userId())) {
            throw new ApiException(ErrorCode.SAME_APPROVER, "Another operator must approve a refund you requested.");
        }
        transaction.executeWithoutResult(status -> {
            refunds.recordApproval(refundId, actor.userId(), decision.name(), note);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("decision", decision.name());
            detail.put("note", note);
            detail.put("amount", refund.amount().toPlainString());
            detail.put("requested_by", refund.requestedBy());
            audit.record(auditActor(actor), "REFUND_" + decision.name(), "REFUND", refundId.toString(), detail);
            if (decision == RefundDecision.REJECTED) {
                refunds.markStatus(refundId, "REJECTED");
                return;
            }
            refunds.markStatus(refundId, "REQUESTED");
            PaymentState from = payments.findById(refund.paymentId()).orElseThrow().state();
            PaymentStateMachine.Outcome moved = machine.move(refund.paymentId(), from, PaymentState.REFUND_PENDING,
                    "Refund approved by a second operator: " + refund.reason(), actor.userId());
            if (moved != PaymentStateMachine.Outcome.MOVED) {
                throw new ApiException(ErrorCode.STATE_CONFLICT, "The payment changed meanwhile; the refund cannot go ahead.");
            }
        });
    }

    @Override
    public RefundRequest resolve(UUID paymentId, Actor actor, Resolution outcome, String note) {
        if (!"SUPERVISOR".equals(actor.role())) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Only a supervisor can resolve a payment under review.");
        }
        PaymentRepository.Payment p = payments.findById(paymentId).orElseThrow(PaymentBackOffice::notFound);
        if (p.state() != PaymentState.MANUAL_REVIEW) {
            throw new ApiException(ErrorCode.STATE_CONFLICT, "Only payments under manual review can be resolved.");
        }
        if (outcome == Resolution.REFUND) {
            return startRefund(p, actor, "Supervisor resolution: " + note, PaymentState.MANUAL_REVIEW);
        }
        transaction.executeWithoutResult(status -> {
            audit.record(auditActor(actor), "PAYMENT_RESOLVED", "PAYMENT", paymentId.toString(),
                    Map.of("before", "MANUAL_REVIEW", "after", "BILLER_CONFIRMED", "outcome", "COMPLETE", "note", note));
            completion.confirmAndComplete(paymentId, PaymentState.MANUAL_REVIEW, "MANUAL:" + note, actor.userId());
        });
        return null;
    }

    /** Four-eyes: up to ₹5,000 the refund starts now; above, it waits for a different operator. */
    private RefundRequest startRefund(PaymentRepository.Payment p, Actor actor, String reason, PaymentState from) {
        var existing = refunds.findByPayment(p.id());
        boolean needsApproval = p.total().compareTo(APPROVAL_THRESHOLD) > 0;
        String newStatus = needsApproval ? "AWAITING_APPROVAL" : "REQUESTED";
        if (existing.isPresent()) {
            String status = existing.get().status();
            if ("AWAITING_APPROVAL".equals(status)) {
                throw new ApiException(ErrorCode.SECOND_APPROVER_REQUIRED, "This refund is waiting for a second operator's approval.");
            }
            // A refund that failed (transition 11) may be tried again by a supervisor (13): reopen it.
            if (!("FAILED".equals(status) && from == PaymentState.MANUAL_REVIEW)) {
                throw new ApiException(ErrorCode.PAYMENT_NOT_REFUNDABLE, "A refund for this payment already exists (" + status + ").");
            }
        }
        UUID refundId = existing.map(RefundRepository.Refund::id).orElseGet(Ids::newId);
        transaction.executeWithoutResult(status -> {
            if (existing.isPresent()) {
                refunds.reopen(refundId, newStatus, reason, actor.userId());
            } else {
                refunds.insertIfAbsent(refundId, p.id(), p.total(), newStatus, reason, actor.userId());
            }
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("amount", p.total().toPlainString());
            detail.put("reason", reason);
            detail.put("needs_approval", needsApproval);
            audit.record(auditActor(actor), "REFUND_REQUESTED", "PAYMENT", p.id().toString(), detail);
            if (!needsApproval) {
                machine.move(p.id(), from, PaymentState.REFUND_PENDING, reason, actor.userId());
            }
        });
        return new RefundRequest(refundId, needsApproval);
    }

    private static Audit.Actor auditActor(Actor actor) {
        return new Audit.Actor(actor.userId(), actor.role(), actor.ip());
    }

    private static ApiException notFound() {
        return new ApiException(ErrorCode.NOT_FOUND, "No such payment or refund.");
    }

    private static Summary summary(ResultSet rs, int n) throws SQLException {
        return new Summary(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getObject("biller_id", UUID.class),
                rs.getObject("bill_id", UUID.class), PaymentState.valueOf(rs.getString("state")), rs.getBigDecimal("amount"),
                rs.getBigDecimal("fee"), instant(rs, "created_at"), instant(rs, "state_entered_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

}
