package com.billpay.disputes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Open disputes, for the operator work queue. */
public interface OpenDisputes {

    record Item(UUID disputeId, UUID paymentId, String raisedByRole, String status, String reason, Instant createdAt) {
    }

    List<Item> open();
}
