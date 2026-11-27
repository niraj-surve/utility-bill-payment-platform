package com.billpay.billers;

import java.util.UUID;

/**
 * A biller told us, by a verified callback, that it has a result for the payment with this
 * reference. Listeners treat it as "ask the biller now", not as the result itself: the status
 * check fetches the definite answer through the normal, guarded path.
 */
public record BillerCallbackReceived(UUID billerId, String reference) {
}
