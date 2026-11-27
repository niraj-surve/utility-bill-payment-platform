package com.billpay.billers;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A bill as every biller adapter returns it: the same shape whatever the biller's own format
 * (FR-BF-1). The raw response is kept for traceability (FR-BF-4).
 *
 * @param billRef     the biller's own bill number
 * @param amount      exact rupees with two decimals; never a double
 * @param payable     false when the biller will not accept payment (for example, under dispute)
 * @param rawResponse the biller's answer exactly as received
 */
public record FetchedBill(
        String billRef,
        LocalDate billDate,
        LocalDate dueDate,
        BigDecimal amount,
        Status status,
        boolean payable,
        String rawResponse) {

    public enum Status { UNPAID, PAID, OVERDUE }
}
