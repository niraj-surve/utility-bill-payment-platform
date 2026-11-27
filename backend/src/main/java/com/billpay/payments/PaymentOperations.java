package com.billpay.payments;

import java.util.UUID;

/** Operator and supervisor actions on payments. Every one is audited with its actor and reason. */
public interface PaymentOperations {

    record Actor(String userId, String role, String ip) {
    }

    enum RefundDecision { APPROVED, REJECTED }

    enum Resolution { COMPLETE, REFUND }

    /** The refund was sent at once, or waits for a second operator (above ₹5,000). */
    record RefundRequest(UUID refundId, boolean awaitingApproval) {
    }

    /** Ask the biller about this payment now (BILLER_UNKNOWN) or try paying it again now (GATEWAY_PAID). */
    void recheck(UUID paymentId, Actor actor);

    /** Only for a payment the biller has not been paid for (GATEWAY_PAID). */
    RefundRequest requestRefund(UUID paymentId, Actor actor, String reason);

    /** A different operator approves or rejects a refund awaiting approval. */
    void decideRefund(UUID refundId, Actor actor, RefundDecision decision, String note);

    /** Supervisor only: the only way out of MANUAL_REVIEW. */
    RefundRequest resolve(UUID paymentId, Actor actor, Resolution outcome, String note);
}
