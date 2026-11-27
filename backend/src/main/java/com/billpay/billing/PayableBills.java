package com.billpay.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * The billing module's public API for paying bills. The payments module reads bills only through
 * this, never by querying billing's tables (ADR-002: modules talk through public APIs).
 */
public interface PayableBills {

    /** A bill as payments needs it, with the consumer number decrypted for the biller call. */
    record PayableBill(UUID id, UUID userId, UUID billerId, String consumerNumber, String billRef,
            BigDecimal amount, LocalDate dueDate, Status status, boolean payable) {

        public enum Status { UNPAID, PAID, OVERDUE }
    }

    /** The bill, only if it belongs to this user (FR-ID-4). */
    Optional<PayableBill> findOwned(UUID userId, UUID billId);

    /** Any bill by id, for background work such as the biller payment after a webhook. */
    Optional<PayableBill> findById(UUID billId);

    /** Called when a payment completes: the bill shows as paid from then on. */
    void markPaid(UUID billId);
}
