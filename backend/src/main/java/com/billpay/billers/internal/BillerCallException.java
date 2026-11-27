package com.billpay.billers.internal;

/** A biller call that did not give a definite answer: counted as a failure by the circuit breaker. */
class BillerCallException extends RuntimeException {

    BillerCallException(String message) {
        super(message);
    }
}
