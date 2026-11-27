package com.billpay.reconciliation;

import java.util.List;
import java.util.UUID;

/** Open reconciliation mismatches, for the operator work queue. */
public interface ReconciliationExceptions {

    record Item(UUID itemId, UUID runId, UUID paymentId, String result, String detail, String status) {
    }

    List<Item> open();
}
