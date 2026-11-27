package com.billpay.shared;

import java.util.Map;
import java.util.UUID;

/**
 * Publishing events to Kafka reliably (ADR-006): an event is written to the outbox table in the
 * same database transaction as the change it describes, and a publisher sends it afterwards. A
 * crash can never lose an event or announce a change that was rolled back.
 */
public interface Outbox {

    /** Topics (one per event family, three partitions, payment id as key). */
    String PAYMENT_EVENTS = "payment.events";
    String BILLING_EVENTS = "billing.events";
    String DISPUTE_EVENTS = "dispute.events";

    /** Must be called inside the caller's transaction. */
    void append(String topic, UUID aggregateId, String eventType, Map<String, Object> payload);
}
