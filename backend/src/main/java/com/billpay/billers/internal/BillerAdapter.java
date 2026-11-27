package com.billpay.billers.internal;

import com.billpay.billers.BillFetchResult;
import com.billpay.billers.BillerPayResult;
import com.billpay.billers.BillerStatusResult;
import java.math.BigDecimal;

/**
 * One biller's translator: speaks that biller's protocol and format, and answers in the platform's
 * terms. Adapters only translate; timeouts and the circuit breaker are added around them by
 * {@link BillerCallExecutor}.
 * <p>
 * An adapter returns definite answers ({@code Found}, {@code ConsumerNotFound}) and throws for
 * anything else (5xx, bad response), so the circuit breaker can count it as a failure.
 * For payments the adapter itself sorts definite refusals from "known not processed" answers;
 * timeouts and anything ambiguous become Unknown in {@link BillerCallExecutor}.
 */
interface BillerAdapter {

    /** The biller's code in billers.biller, e.g. MOCK_ELECTRICITY. */
    String code();

    BillFetchResult fetchBill(String consumerNumber);

    BillerPayResult pay(String consumerNumber, BigDecimal amount, String reference);

    BillerStatusResult status(String reference);
}
