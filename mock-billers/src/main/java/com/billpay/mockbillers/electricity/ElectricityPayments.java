package com.billpay.mockbillers.electricity;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * Payments the electricity company has accepted, stored by the caller's reference (FR-MB-3): the
 * same reference never creates a second payment, it just returns the first one again. In memory,
 * so a restart of the mock starts fresh.
 */
@Component
class ElectricityPayments {

    record Payment(String reference, String consumerNo, BigDecimal amount, String receiptNo, String status, Instant paidAt) {
    }

    sealed interface Outcome {
        record Accepted(Payment payment) implements Outcome {}
        record Refused(String errorCode, String message) implements Outcome {}
    }

    private final Map<String, Payment> byReference = new ConcurrentHashMap<>();
    private final Map<String, String> paidConsumers = new ConcurrentHashMap<>();
    private final AtomicLong receiptSequence = new AtomicLong(100_000);
    private final ElectricityAccounts accounts;
    private final Clock clock;

    ElectricityPayments(ElectricityAccounts accounts, Clock clock) {
        this.accounts = accounts;
        this.clock = clock;
    }

    synchronized Outcome pay(String consumerNo, BigDecimal amount, String reference) {
        Payment earlier = byReference.get(reference);
        if (earlier != null) {
            return new Outcome.Accepted(earlier);   // a retry of a payment we already took
        }
        var bill = accounts.currentBill(consumerNo).orElse(null);
        if (bill == null) {
            return new Outcome.Refused("CONSUMER_NOT_FOUND", "No such consumer");
        }
        if (isPaid(consumerNo) || "PAID".equals(bill.status())) {
            return new Outcome.Refused("BILL_ALREADY_PAID", "This bill is already paid");
        }
        if (!bill.payable()) {
            return new Outcome.Refused("NOT_PAYABLE", "This bill cannot be paid online");
        }
        if (amount.compareTo(bill.amountDue()) != 0) {
            return new Outcome.Refused("AMOUNT_MISMATCH", "Amount does not match the bill");
        }
        Payment payment = new Payment(reference, consumerNo, amount, "ER-" + receiptSequence.incrementAndGet(),
                "ACCEPTED", clock.instant());
        byReference.put(reference, payment);
        paidConsumers.put(consumerNo, reference);
        return new Outcome.Accepted(payment);
    }

    Optional<Payment> find(String reference) {
        return Optional.ofNullable(byReference.get(reference));
    }

    boolean isPaid(String consumerNo) {
        return paidConsumers.containsKey(consumerNo);
    }
}
