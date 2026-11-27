package com.billpay.payments.internal;

import com.billpay.payments.PaymentState;
import com.billpay.payments.PaymentStateChanged;
import com.billpay.scheduler.Jobs;
import com.billpay.shared.Ids;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Schedules the work a state change needs, inside the same transaction as the change (a plain
 * {@code @EventListener} runs synchronously in the publisher's transaction). So a payment can never
 * be GATEWAY_PAID without a job to pay the biller, or BILLER_UNKNOWN without a status check.
 */
@Component
class PaymentFollowUps {

    static final String BILLER_PAY = "BILLER_PAY";
    static final String BILLER_STATUS_CHECK = "BILLER_STATUS_CHECK";
    static final String REFUND_CREATE = "REFUND_CREATE";

    private final Jobs jobs;
    private final RefundRepository refunds;
    private final PaymentRepository payments;
    private final Clock clock;

    PaymentFollowUps(Jobs jobs, RefundRepository refunds, PaymentRepository payments, Clock clock) {
        this.jobs = jobs;
        this.refunds = refunds;
        this.payments = payments;
        this.clock = clock;
    }

    @EventListener
    public void on(PaymentStateChanged change) {
        Map<String, String> payload = Map.of("payment_id", change.paymentId().toString());
        if (change.to() == PaymentState.GATEWAY_PAID) {
            // 1 attempt + 5 retries over about 30 minutes for "not processed" answers.
            jobs.schedule(BILLER_PAY, "biller-pay:" + change.paymentId(), payload, clock.instant(), 6);
        } else if (change.to() == PaymentState.BILLER_UNKNOWN) {
            jobs.schedule(BILLER_STATUS_CHECK, "biller-status:" + change.paymentId(), payload,
                    clock.instant().plus(Duration.ofSeconds(30)), 20);
        } else if (change.to() == PaymentState.REFUND_PENDING) {
            // A refund an operator asked for may already exist (waiting for a second approval);
            // otherwise this is an automatic refund for the full amount, sent right away.
            PaymentRepository.Payment payment = payments.findById(change.paymentId()).orElseThrow();
            refunds.insertIfAbsent(Ids.newId(), payment.id(), payment.total(), "REQUESTED", change.reason(), change.actor());
            if ("REQUESTED".equals(refunds.findByPayment(payment.id()).orElseThrow().status())) {
                // One job per refund attempt: a refund reopened after failing gets a fresh job.
                long attempt = payments.history(payment.id()).stream().filter(h -> h.toState() == PaymentState.REFUND_PENDING).count();
                jobs.schedule(REFUND_CREATE, "refund-create:" + payment.id() + ":" + attempt, payload, clock.instant(), 6);
            }
        }
    }
}
