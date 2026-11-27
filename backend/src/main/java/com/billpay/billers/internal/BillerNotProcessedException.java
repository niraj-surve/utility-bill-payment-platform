package com.billpay.billers.internal;

/**
 * The biller said, or the network proved, that nothing was processed (connection refused,
 * "busy, retry later", our credentials refused). Counted as a failure by the circuit breaker,
 * but reported as NotProcessed: a retry with the same reference is safe.
 */
class BillerNotProcessedException extends RuntimeException {

    BillerNotProcessedException(String message) {
        super(message);
    }
}
