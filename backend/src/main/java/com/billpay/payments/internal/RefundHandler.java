package com.billpay.payments.internal;

import com.billpay.gateway.GatewayClient;
import com.billpay.payments.PaymentState;
import com.billpay.scheduler.JobHandler;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends a refund to the gateway (transitions 7, 8, 13 lead here) and settles it (10), or hands it
 * to an operator when it keeps failing (11). The refund id is the idempotency key, so a retry
 * after a crash can never refund twice.
 */
@Component
class RefundHandler implements JobHandler {

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final GatewayOrderRepository orders;
    private final GatewayClient gateway;
    private final PaymentStateMachine machine;
    private final TransactionTemplate transaction;

    RefundHandler(PaymentRepository payments, RefundRepository refunds, GatewayOrderRepository orders,
            GatewayClient gateway, PaymentStateMachine machine, TransactionTemplate transaction) {
        this.payments = payments;
        this.refunds = refunds;
        this.orders = orders;
        this.gateway = gateway;
        this.machine = machine;
        this.transaction = transaction;
    }

    @Override
    public String type() {
        return PaymentFollowUps.REFUND_CREATE;
    }

    @Override
    public Result handle(Job job) {
        UUID paymentId = UUID.fromString(job.payload().get("payment_id"));
        if (payments.findById(paymentId).orElseThrow().state() != PaymentState.REFUND_PENDING) {
            return new Done();
        }
        RefundRepository.Refund refund = refunds.findByPayment(paymentId).orElseThrow();
        if (!refund.status().equals("REQUESTED") && !refund.status().equals("CREATED")) {
            return new Done();
        }
        String gatewayPaymentId = orders.findByPayment(paymentId).map(GatewayOrderRepository.GatewayOrder::razorpayPaymentId).orElse(null);
        if (gatewayPaymentId == null) {
            return new Dead("No captured gateway payment to refund for " + paymentId);
        }
        try {
            GatewayClient.GatewayRefund created = gateway.refund(gatewayPaymentId, refund.amount(), refund.id().toString());
            refunds.markCreated(refund.id(), created.refundId());
            if (created.processed()) {
                settle(refunds.findById(refund.id()).orElseThrow(), "Gateway refunded " + created.refundId(), "GATEWAY");
            }
            return new Done();   // otherwise the refund.processed webhook settles it
        } catch (GatewayClient.GatewayUnavailableException e) {
            if (job.isLastAttempt()) {
                fail(refund, "Refund failed " + job.attempt() + " times: " + e.getMessage());
                return new Done();
            }
            return new RetryLater("Gateway refund failed: " + e.getMessage());
        }
    }

    /** Transition 10: the money is back with the customer's bank. Safe to call twice. */
    PaymentStateMachine.Outcome settle(RefundRepository.Refund refund, String reason, String actor) {
        return transaction.execute(status -> {
            refunds.markStatus(refund.id(), "PROCESSED");
            return machine.move(refund.paymentId(), PaymentState.REFUND_PENDING, PaymentState.REFUNDED, reason, actor);
        });
    }

    /** Transition 11: an operator takes over. */
    PaymentStateMachine.Outcome fail(RefundRepository.Refund refund, String reason) {
        return transaction.execute(status -> {
            refunds.markStatus(refund.id(), "FAILED");
            return machine.move(refund.paymentId(), PaymentState.REFUND_PENDING, PaymentState.MANUAL_REVIEW, reason, "SYSTEM");
        });
    }
}
