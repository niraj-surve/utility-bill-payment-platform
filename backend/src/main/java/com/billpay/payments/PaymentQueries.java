package com.billpay.payments;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Read-only views of payments for the back office (ops module) and the biller portal. */
public interface PaymentQueries {

    record Filter(PaymentState state, UUID userId, UUID billerId, LocalDate from, LocalDate to,
            BigDecimal amountMin, BigDecimal amountMax, int limit) {
    }

    record Summary(UUID id, UUID userId, UUID billerId, UUID billId, PaymentState state, BigDecimal amount,
            BigDecimal fee, Instant createdAt, Instant stateEnteredAt) {
    }

    record TimelineEntry(PaymentState fromState, PaymentState toState, String reason, String actor, Instant at) {
    }

    record GatewayEvent(String eventId, String type, String outcome, Instant receivedAt, Instant processedAt) {
    }

    record Refund(UUID id, BigDecimal amount, String status, String reason, String requestedBy, String razorpayRefundId,
            Instant createdAt) {
    }

    record Detail(Summary payment, List<TimelineEntry> timeline, String razorpayOrderId, String razorpayPaymentId,
            List<GatewayEvent> gatewayEvents, Optional<Refund> refund, Optional<String> receiptNumber) {
    }

    /** One payment as reconciliation compares it: our numbers and what the gateway recorded. */
    record ReconciliationView(UUID id, UUID billerId, PaymentState state, BigDecimal amount, BigDecimal total,
            String gatewayOrderStatus, Long gatewayAmountPaise) {
    }

    /** Payments created on this India date. */
    List<ReconciliationView> forReconciliation(LocalDate day);

    List<Summary> search(Filter filter);

    Optional<Detail> detail(UUID paymentId);

    /** MANUAL_REVIEW, BILLER_UNKNOWN for over 15 minutes, anything non-final for over an hour. */
    List<Summary> needingAttention();

    List<Refund> refundsAwaitingApproval();

    Map<PaymentState, Long> countsByState();

    /** Share of payments finished in the last 24 hours that completed (0 to 1). */
    double successRateLast24h();
}
