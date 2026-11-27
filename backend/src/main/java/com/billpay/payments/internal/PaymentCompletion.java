package com.billpay.payments.internal;

import com.billpay.billing.PayableBills;
import com.billpay.payments.PaymentState;
import java.time.Clock;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The happy ending (transitions 3/6/12 then 4): the biller confirmed, so the payment becomes
 * BILLER_CONFIRMED; then, in one transaction, the receipt is issued, the bill is marked paid and
 * the payment is COMPLETED. Safe to repeat: every step checks it has not already happened.
 */
@Component
class PaymentCompletion {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final PaymentStateMachine machine;
    private final PaymentRepository payments;
    private final ReceiptRepository receipts;
    private final PayableBills bills;
    private final TransactionTemplate transaction;
    private final Clock clock;

    PaymentCompletion(PaymentStateMachine machine, PaymentRepository payments, ReceiptRepository receipts,
            PayableBills bills, TransactionTemplate transaction, Clock clock) {
        this.machine = machine;
        this.payments = payments;
        this.receipts = receipts;
        this.bills = bills;
        this.transaction = transaction;
        this.clock = clock;
    }

    void confirmAndComplete(UUID paymentId, PaymentState from, String billerReceipt, String actor) {
        machine.move(paymentId, from, PaymentState.BILLER_CONFIRMED, "Biller accepted the payment, receipt " + billerReceipt, actor);
        complete(paymentId, billerReceipt);
    }

    void complete(UUID paymentId, String billerReceipt) {
        transaction.executeWithoutResult(status -> {
            PaymentRepository.Payment payment = payments.findById(paymentId).orElseThrow();
            if (payment.state() != PaymentState.BILLER_CONFIRMED) {
                return;
            }
            receipts.insertIfAbsent(paymentId, receiptNumber(paymentId), billerReceipt, clock.instant());
            bills.markPaid(payment.billId());
            machine.move(paymentId, PaymentState.BILLER_CONFIRMED, PaymentState.COMPLETED, "Receipt issued", "SYSTEM");
        });
    }

    /** BP-20261127-1A2B3C4D5E: the India date plus the end of the payment id, unique and readable. */
    private String receiptNumber(UUID paymentId) {
        String day = DAY.format(clock.instant().atZone(ZoneId.of("Asia/Kolkata")));
        String id = paymentId.toString().replace("-", "");
        return "BP-" + day + "-" + id.substring(id.length() - 10).toUpperCase(Locale.ROOT);
    }
}
