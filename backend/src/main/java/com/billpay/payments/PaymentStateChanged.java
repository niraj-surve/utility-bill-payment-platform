package com.billpay.payments;

import java.time.Instant;
import java.util.UUID;

/**
 * Published inside the transaction that moved a payment. Listeners use
 * {@code @TransactionalEventListener} so they act only once the move is committed.
 */
public record PaymentStateChanged(UUID paymentId, PaymentState from, PaymentState to, String reason, String actor, Instant at) {
}
