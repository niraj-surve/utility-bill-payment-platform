package com.billpay.payments.internal;

import com.billpay.billers.BillerService;
import com.billpay.billers.BillerStatusResult;
import com.billpay.payments.PaymentState;
import com.billpay.scheduler.JobHandler;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Resolves BILLER_UNKNOWN by asking the biller about the same reference with growing delays, until
 * it gives a definite answer (Architecture: "only a definite answer leads to completion or a
 * refund"). Transitions 6, 8 and 9.
 */
@Component
class BillerStatusCheckHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(BillerStatusCheckHandler.class);

    /** "Not found" this many times in a row means the biller never received it: refund. */
    static final int NOT_FOUND_LIMIT = 6;

    private final PaymentRepository payments;
    private final BillerService billers;
    private final PaymentStateMachine machine;
    private final PaymentCompletion completion;
    private final Clock clock;

    BillerStatusCheckHandler(PaymentRepository payments, BillerService billers, PaymentStateMachine machine,
            PaymentCompletion completion, Clock clock) {
        this.payments = payments;
        this.billers = billers;
        this.machine = machine;
        this.completion = completion;
        this.clock = clock;
    }

    @Override
    public String type() {
        return PaymentFollowUps.BILLER_STATUS_CHECK;
    }

    @Override
    public Result handle(Job job) {
        UUID paymentId = UUID.fromString(job.payload().get("payment_id"));
        PaymentRepository.Payment payment = payments.findById(paymentId).orElseThrow();
        if (payment.state() != PaymentState.BILLER_UNKNOWN) {
            return new Done();
        }
        if (Duration.between(payment.stateEnteredAt(), clock.instant()).toHours() >= 1) {
            log.error("OPERATOR ALERT: payment {} has waited over an hour for its biller's answer", paymentId);
        }

        return switch (billers.status(payment.billerId(), paymentId.toString())) {
            case BillerStatusResult.Accepted accepted when accepted.amount().compareTo(payment.amount()) == 0 -> {
                completion.confirmAndComplete(paymentId, PaymentState.BILLER_UNKNOWN, accepted.billerReceipt(), "STATUS_CHECK");
                yield new Done();
            }
            case BillerStatusResult.Accepted accepted -> {
                machine.move(paymentId, PaymentState.BILLER_UNKNOWN, PaymentState.MANUAL_REVIEW,
                        "Biller took ₹" + accepted.amount().toPlainString() + " but we sent ₹" + payment.amount().toPlainString(),
                        "STATUS_CHECK");
                log.error("OPERATOR ALERT: payment {} amount differs at the biller", paymentId);
                yield new Done();
            }
            case BillerStatusResult.Rejected rejected -> {
                machine.move(paymentId, PaymentState.BILLER_UNKNOWN, PaymentState.REFUND_PENDING,
                        "Biller rejected the payment: " + rejected.reasonCode(), "STATUS_CHECK");
                yield new Done();
            }
            case BillerStatusResult.NotFound notFound -> {
                if (job.attempt() >= NOT_FOUND_LIMIT) {
                    machine.move(paymentId, PaymentState.BILLER_UNKNOWN, PaymentState.REFUND_PENDING,
                            "Biller has no record of the payment after " + job.attempt() + " checks", "STATUS_CHECK");
                    yield new Done();
                }
                yield new RetryAt(clock.instant().plus(delay(job.attempt())), "Not found at the biller yet");
            }
            case BillerStatusResult.Pending pending ->
                    new RetryAt(clock.instant().plus(delay(job.attempt())), "No answer: " + pending.reason());
        };
    }

    /** 30 s, 1, 2, 4, 8 minutes, then every 15 minutes. */
    static Duration delay(int attempt) {
        return Duration.ofSeconds(Math.min(30L << Math.max(0, attempt - 1), Duration.ofMinutes(15).toSeconds()));
    }
}
