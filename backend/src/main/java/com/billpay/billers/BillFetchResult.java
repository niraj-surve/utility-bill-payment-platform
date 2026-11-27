package com.billpay.billers;

/**
 * Every possible answer to "fetch the current bill". A sealed interface lists all cases, so the
 * compiler makes callers handle each one; nothing is signalled by an exception.
 */
public sealed interface BillFetchResult {

    /** The biller answered with a bill. */
    record Found(FetchedBill bill) implements BillFetchResult {
    }

    /** The biller does not know this consumer number (a definite answer, not an error). */
    record ConsumerNotFound() implements BillFetchResult {
    }

    /**
     * The biller could not be asked or did not answer properly: down, too slow, circuit open, or
     * disabled by a supervisor. Other billers are unaffected (FR-BF-3).
     *
     * @param reason CIRCUIT_OPEN, TIMEOUT, BUSY, ERROR or DISABLED
     */
    record Unavailable(String reason) implements BillFetchResult {
    }

    /** No biller has this id. */
    record UnknownBiller() implements BillFetchResult {
    }
}
