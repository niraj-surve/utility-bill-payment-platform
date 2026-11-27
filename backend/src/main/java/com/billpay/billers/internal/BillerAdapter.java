package com.billpay.billers.internal;

import com.billpay.billers.BillFetchResult;

/**
 * One biller's translator: speaks that biller's protocol and format, and answers in the platform's
 * terms. Adapters only translate; timeouts and the circuit breaker are added around them by
 * {@link BillerCallExecutor}.
 * <p>
 * An adapter returns definite answers ({@code Found}, {@code ConsumerNotFound}) and throws for
 * anything else (5xx, bad response), so the circuit breaker can count it as a failure.
 * The full BillerClient interface (pay, status) grows in phase 2.
 */
interface BillerAdapter {

    /** The biller's code in billers.biller, e.g. MOCK_ELECTRICITY. */
    String code();

    BillFetchResult fetchBill(String consumerNumber);
}
