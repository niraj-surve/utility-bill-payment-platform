package com.billpay.shared;

import java.util.UUID;

/**
 * Consumer de-duplication (ADR-008). Kafka and the outbox deliver at least once, so a consumer
 * calls {@link #firstTime} in the same transaction as its work: false means the event was already
 * handled and the work must be skipped.
 */
public interface ProcessedEvents {

    boolean firstTime(String consumer, UUID eventId);
}
