package com.billpay.payments.internal;

import com.billpay.billers.BillerPayResult;
import com.billpay.billers.BillerService;
import com.billpay.billing.PayableBills;
import com.billpay.payments.PaymentState;
import com.billpay.scheduler.JobHandler;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

/**
 * Pays the biller after the gateway confirmed the money (Architecture: payment runtime flow). The
 * biller is called outside any database transaction (ADR-009), always with the payment id as the
 * reference, so a retry can never pay twice.
 */
@Component
class BillerPayHandler implements JobHandler {

    private final PaymentRepository payments;
    private final PayableBills bills;
    private final BillerService billers;
    private final PaymentStateMachine machine;
    private final PaymentCompletion completion;
    private final Clock clock;

    BillerPayHandler(PaymentRepository payments, PayableBills bills, BillerService billers, PaymentStateMachine machine,
            PaymentCompletion completion, Clock clock) {
        this.payments = payments;
        this.bills = bills;
        this.billers = billers;
        this.machine = machine;
        this.completion = completion;
        this.clock = clock;
    }

    @Override
    public String type() {
        return PaymentFollowUps.BILLER_PAY;
    }

    @Override
    public Result handle(Job job) {
        UUID paymentId = UUID.fromString(job.payload().get("payment_id"));
        PaymentRepository.Payment payment = payments.findById(paymentId).orElseThrow();
        if (payment.state() != PaymentState.GATEWAY_PAID) {
            return new Done();   // already handled (a repeat run after a crash, for example)
        }
        PayableBills.PayableBill bill = bills.findById(payment.billId()).orElseThrow();

        BillerPayResult result = billers.pay(payment.billerId(), bill.consumerNumber(), payment.amount(), paymentId.toString());
        return switch (result) {
            case BillerPayResult.Accepted accepted -> {
                completion.confirmAndComplete(paymentId, PaymentState.GATEWAY_PAID, accepted.billerReceipt(), "BILLER");
                yield new Done();
            }
            case BillerPayResult.Rejected rejected -> {
                machine.move(paymentId, PaymentState.GATEWAY_PAID, PaymentState.REFUND_PENDING,
                        "Biller refused the payment: " + rejected.reasonCode(), "BILLER");
                yield new Done();
            }
            case BillerPayResult.Unknown unknown -> {
                // The biller may have taken the money: never fail it, ask again later (status check job).
                machine.move(paymentId, PaymentState.GATEWAY_PAID, PaymentState.BILLER_UNKNOWN,
                        "No clear answer from the biller (" + unknown.reason() + ")", "BILLER");
                yield new Done();
            }
            case BillerPayResult.NotProcessed notProcessed -> {
                if (job.isLastAttempt()) {
                    machine.move(paymentId, PaymentState.GATEWAY_PAID, PaymentState.REFUND_PENDING,
                            "Biller did not process the payment after " + job.attempt() + " attempts", "SYSTEM");
                    yield new Done();
                }
                yield new RetryAt(clock.instant().plus(retryDelay(job.attempt())), "Biller did not process: " + notProcessed.reason());
            }
        };
    }

    /** 1, 2, 4, 8, 16 minutes (about 30 in all), each with up to 20% jitter. */
    static Duration retryDelay(int attempt) {
        long minutes = 1L << Math.max(0, attempt - 1);
        long jitterSeconds = (long) (minutes * 60 * 0.2 * ThreadLocalRandom.current().nextDouble());
        return Duration.ofMinutes(minutes).plusSeconds(jitterSeconds);
    }
}
