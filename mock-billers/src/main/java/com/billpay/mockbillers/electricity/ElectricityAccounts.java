package com.billpay.mockbillers.electricity;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The electricity company's customers and their current bills, kept in memory. The set is fixed
 * so demos and tests can rely on it; dates are relative to today so the bills always look current.
 * Each consumer exercises a different case in the platform.
 */
@Component
class ElectricityAccounts {

    /** One customer's current bill, as the electricity company stores it. */
    record Bill(String consumerNo, String customerName, String billNo, LocalDate billDate, LocalDate dueDate,
            BigDecimal amountDue, String status, boolean payable) {
    }

    private record Customer(String name, String amount, int dueInDays, String status, boolean payable) {
    }

    private static final Map<String, Customer> CUSTOMERS = Map.of(
            "1000000001", new Customer("Asha Rao", "1845.00", 10, "UNPAID", true),       // the everyday case
            "1000000002", new Customer("Ravi Kumar", "642.50", 3, "UNPAID", true),       // due soon: reminders
            "1000000003", new Customer("Meera Iyer", "1210.00", 12, "PAID", false),      // nothing to pay
            "1000000004", new Customer("Sunrise Textiles", "75000.00", 15, "UNPAID", true), // above the ₹50,000 cap
            "1000000005", new Customer("Kiran Patel", "2310.75", -2, "OVERDUE", true),   // past due date
            "1000000006", new Customer("Farah Khan", "980.00", 7, "UNPAID", false));     // under dispute at the biller

    private final Clock clock;

    ElectricityAccounts(Clock clock) {
        this.clock = clock;
    }

    Optional<Bill> currentBill(String consumerNo) {
        Customer customer = CUSTOMERS.get(consumerNo);
        if (customer == null) {
            return Optional.empty();
        }
        LocalDate today = LocalDate.now(clock);
        LocalDate dueDate = today.plusDays(customer.dueInDays());
        LocalDate billDate = dueDate.minusDays(20);
        String billNo = "EB-" + billDate.format(DateTimeFormatter.ofPattern("yyyyMM")) + "-" + consumerNo.substring(6);
        return Optional.of(new Bill(consumerNo, customer.name(), billNo, billDate, dueDate,
                new BigDecimal(customer.amount()), customer.status(), customer.payable()));
    }
}
