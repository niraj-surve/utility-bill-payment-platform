package com.billpay.billers;

import java.util.UUID;

/**
 * The billers module's public API for other modules. Callers never see adapters, HTTP or
 * Resilience4j: they ask for a bill and get one of the {@link BillFetchResult} cases.
 */
public interface BillerService {

    /** Asks the biller for the current bill of a consumer number, through timeout and circuit breaker. */
    BillFetchResult fetchBill(UUID billerId, String consumerNumber);

    /**
     * Whether a payment may start now: the biller is enabled and its circuit breaker is not open.
     * Checked before a payment is created, so the customer is never charged for a biller we
     * already know is down (BILLER_UNAVAILABLE: "no payment was created").
     */
    boolean isAvailable(UUID billerId);
}
