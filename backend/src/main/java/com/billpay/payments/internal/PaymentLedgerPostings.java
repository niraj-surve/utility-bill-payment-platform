package com.billpay.payments.internal;

import static com.billpay.ledger.Ledger.Account.BILLER_PAYABLE;
import static com.billpay.ledger.Ledger.Account.GATEWAY_CLEARING;
import static com.billpay.ledger.Ledger.Account.PLATFORM_FEE;
import static com.billpay.ledger.Ledger.Account.REFUND_CLEARING;
import static com.billpay.ledger.Ledger.Account.USER_FUNDS;
import static com.billpay.ledger.Ledger.Leg.credit;
import static com.billpay.ledger.Ledger.Leg.debit;

import com.billpay.ledger.Ledger;
import com.billpay.payments.PaymentStateChanged;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Posts the ledger entries for each state change, in the same transaction as the change
 * (Architecture: payment state machine, side effects). A crash can never leave a payment moved
 * without its money recorded, or the other way round.
 */
@Component
class PaymentLedgerPostings {

    private final Ledger ledger;
    private final PaymentRepository payments;

    PaymentLedgerPostings(Ledger ledger, PaymentRepository payments) {
        this.ledger = ledger;
        this.payments = payments;
    }

    @EventListener
    public void on(PaymentStateChanged change) {
        PaymentRepository.Payment p = payments.findById(change.paymentId()).orElseThrow();
        BigDecimal total = p.total();
        switch (change.to()) {
            // 1: the gateway holds the customer's money, which we owe to the customer until passed on.
            case GATEWAY_PAID -> ledger.post(p.id(), Ledger.Kind.CAPTURE, "Captured at the gateway",
                    List.of(debit(GATEWAY_CLEARING, total), credit(USER_FUNDS, total)));
            // 3, 6, 12: the biller took the bill amount; the fee is now ours.
            case BILLER_CONFIRMED -> {
                // After a refund that failed (11, then 12) the money sits in refund clearing, not user funds.
                Ledger.Account source = ledger.hasPosted(p.id(), Ledger.Kind.REFUND)
                        && !ledger.hasPosted(p.id(), Ledger.Kind.REFUND_SETTLED) ? REFUND_CLEARING : USER_FUNDS;
                ledger.post(p.id(), Ledger.Kind.BILLER_PAY, "Paid to the biller",
                        List.of(debit(source, p.amount()), credit(BILLER_PAYABLE, p.amount())));
                if (p.fee().signum() > 0) {
                    ledger.post(p.id(), Ledger.Kind.FEE, "Convenience fee",
                            List.of(debit(source, p.fee()), credit(PLATFORM_FEE, p.fee())));
                }
            }
            // 7, 8, 13: the customer's money is on its way back.
            case REFUND_PENDING -> ledger.post(p.id(), Ledger.Kind.REFUND, "Refund started",
                    List.of(debit(USER_FUNDS, total), credit(REFUND_CLEARING, total)));
            // 10: the gateway returned it.
            case REFUNDED -> ledger.post(p.id(), Ledger.Kind.REFUND_SETTLED, "Refund settled",
                    List.of(debit(REFUND_CLEARING, total), credit(GATEWAY_CLEARING, total)));
            default -> {
                // INITIATED, COMPLETED, BILLER_UNKNOWN, FAILED, MANUAL_REVIEW move no money.
            }
        }
    }
}
