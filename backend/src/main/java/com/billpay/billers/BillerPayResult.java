package com.billpay.billers;

/**
 * Every possible answer to "pay this bill" (Architecture: key interfaces). The difference between
 * the last two cases is the core of the design: NotProcessed is known safe to retry, Unknown means
 * the biller may have taken the money, so it is never treated as a failure.
 */
public sealed interface BillerPayResult {

    /** The biller took the payment. */
    record Accepted(String billerReceipt) implements BillerPayResult {
    }

    /** The biller definitely refused (wrong amount, already paid, ...). */
    record Rejected(String reasonCode) implements BillerPayResult {
    }

    /** Known not processed (connection refused, circuit open, "busy, retry"): safe to retry. */
    record NotProcessed(String reason) implements BillerPayResult {
    }

    /** Timeout or an ambiguous answer: the biller may or may not have taken it. Never assume failure. */
    record Unknown(String reason) implements BillerPayResult {
    }
}
