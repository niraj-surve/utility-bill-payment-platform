package com.billpay.payments.internal;

import com.billpay.payments.PaymentState;
import com.billpay.payments.PaymentStateChanged;
import com.billpay.shared.Outbox;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Writes the payment events (Architecture: payment.events topic) to the outbox in the same
 * transaction as the state change, keyed by payment id so one payment's events stay in order.
 */
@Component
class PaymentEventPublisher {

    private static final Map<PaymentState, String> EVENT_TYPES = Map.of(
            PaymentState.GATEWAY_PAID, "PaymentGatewayPaid",
            PaymentState.BILLER_CONFIRMED, "PaymentBillerConfirmed",
            PaymentState.COMPLETED, "PaymentCompleted",
            PaymentState.FAILED, "PaymentFailed",
            PaymentState.REFUND_PENDING, "PaymentRefundRequested",
            PaymentState.REFUNDED, "PaymentRefunded",
            PaymentState.MANUAL_REVIEW, "PaymentManualReview",
            PaymentState.BILLER_UNKNOWN, "PaymentBillerUnknown");

    private final Outbox outbox;
    private final PaymentRepository payments;

    PaymentEventPublisher(Outbox outbox, PaymentRepository payments) {
        this.outbox = outbox;
        this.payments = payments;
    }

    @EventListener
    public void on(PaymentStateChanged change) {
        String type = EVENT_TYPES.get(change.to());
        if (type == null) {
            return;
        }
        PaymentRepository.Payment p = payments.findById(change.paymentId()).orElseThrow();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("payment_id", p.id().toString());
        payload.put("user_id", p.userId().toString());
        payload.put("bill_id", p.billId().toString());
        payload.put("biller_id", p.billerId().toString());
        payload.put("amount", p.amount().toPlainString());
        payload.put("fee", p.fee().toPlainString());
        payload.put("total", p.total().toPlainString());
        payload.put("state", change.to().name());
        payload.put("from_state", change.from().name());
        payload.put("reason", change.reason());
        outbox.append(Outbox.PAYMENT_EVENTS, p.id(), type, payload);
    }
}
