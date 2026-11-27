package com.billpay.billers;

import java.math.BigDecimal;

/** The answer to "did you take the payment with this reference?". */
public sealed interface BillerStatusResult {

    record Accepted(BigDecimal amount, String billerReceipt) implements BillerStatusResult {
    }

    record Rejected(String reasonCode) implements BillerStatusResult {
    }

    /** The biller has no payment with this reference. */
    record NotFound() implements BillerStatusResult {
    }

    /** No answer this time (down, timeout): ask again later. */
    record Pending(String reason) implements BillerStatusResult {
    }
}
