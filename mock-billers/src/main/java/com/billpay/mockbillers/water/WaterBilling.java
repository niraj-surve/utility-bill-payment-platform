package com.billpay.mockbillers.water;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * The water board's customers, bills and payments. Its records are refreshed once a day: each bill
 * says "as of" today's date, and a payment made today shows on the bill straight away.
 */
@Component
class WaterBilling {

    record Bill(String consumer, String name, String billNumber, LocalDate issued, LocalDate due, BigDecimal amount,
            String status, LocalDate asOf) {
    }

    record Payment(String reference, String consumer, BigDecimal amount, String receiptNumber, Instant paidAt) {
    }

    private record Customer(String name, String amount, int dueInDays) {
    }

    private static final Map<String, Customer> CUSTOMERS = Map.of(
            "2000000001", new Customer("Asha Rao", "540.00", 12),
            "2000000002", new Customer("Ravi Kumar", "312.75", 2),
            "2000000003", new Customer("Kiran Patel", "1290.00", -5));

    private final Map<String, Payment> byReference = new ConcurrentHashMap<>();
    private final Map<String, String> paidConsumers = new ConcurrentHashMap<>();
    private final AtomicLong receipts = new AtomicLong(500_000);
    private final Clock clock;

    WaterBilling(Clock clock) {
        this.clock = clock;
    }

    Optional<Bill> bill(String consumer) {
        Customer c = CUSTOMERS.get(consumer);
        if (c == null) {
            return Optional.empty();
        }
        LocalDate today = LocalDate.now(clock);
        LocalDate due = today.plusDays(c.dueInDays());
        String status = paidConsumers.containsKey(consumer) ? "PAID" : due.isBefore(today) ? "OVERDUE" : "DUE";
        return Optional.of(new Bill(consumer, c.name(), "WB-" + due.minusDays(25).withDayOfMonth(1) + "-" + consumer.substring(7),
                due.minusDays(25), due, new BigDecimal(c.amount()), status, today));
    }

    sealed interface Outcome {
        record Paid(Payment payment) implements Outcome {}
        record Refused(String code) implements Outcome {}
    }

    synchronized Outcome pay(String consumer, BigDecimal amount, String reference) {
        Payment earlier = byReference.get(reference);
        if (earlier != null) {
            return new Outcome.Paid(earlier);
        }
        Bill bill = bill(consumer).orElse(null);
        if (bill == null) {
            return new Outcome.Refused("UNKNOWN_CONSUMER");
        }
        if ("PAID".equals(bill.status())) {
            return new Outcome.Refused("ALREADY_PAID");
        }
        if (bill.amount().compareTo(amount) != 0) {
            return new Outcome.Refused("WRONG_AMOUNT");
        }
        Payment payment = new Payment(reference, consumer, amount, "WR" + receipts.incrementAndGet(), clock.instant());
        byReference.put(reference, payment);
        paidConsumers.put(consumer, reference);
        return new Outcome.Paid(payment);
    }

    Optional<Payment> payment(String reference) {
        return Optional.ofNullable(byReference.get(reference));
    }
}
