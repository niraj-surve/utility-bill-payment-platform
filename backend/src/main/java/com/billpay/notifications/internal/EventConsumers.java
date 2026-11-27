package com.billpay.notifications.internal;

import com.billpay.billers.BillerService;
import com.billpay.shared.EventEnvelope;
import com.billpay.shared.Outbox;
import com.billpay.shared.ProcessedEvents;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Kafka consumers of the notifications module (ADR-008): each event is first recorded in
 * processed_event in the same transaction as the work, so a redelivered event does nothing.
 * The offset is committed only after that transaction (ack mode record, no auto-commit).
 */
@Component
class EventConsumers {

    private static final Map<String, String> PAYMENT_TEMPLATES = Map.of(
            "PaymentCompleted", "PAYMENT_COMPLETED",
            "PaymentFailed", "PAYMENT_FAILED",
            "PaymentRefundRequested", "PAYMENT_REFUND_REQUESTED",
            "PaymentRefunded", "PAYMENT_REFUNDED",
            "PaymentManualReview", "PAYMENT_MANUAL_REVIEW");

    private final ProcessedEvents processed;
    private final NotificationService notifications;
    private final Reminders reminders;
    private final BillerService billers;
    private final TransactionTemplate transaction;

    EventConsumers(ProcessedEvents processed, NotificationService notifications, Reminders reminders,
            BillerService billers, TransactionTemplate transaction) {
        this.processed = processed;
        this.notifications = notifications;
        this.reminders = reminders;
        this.billers = billers;
        this.transaction = transaction;
    }

    @KafkaListener(topics = Outbox.PAYMENT_EVENTS, groupId = "notifications")
    public void onPaymentEvent(String json) {
        EventEnvelope event = EventEnvelope.fromJson(json);
        String template = PAYMENT_TEMPLATES.get(event.type());
        if (template == null) {
            return;
        }
        transaction.executeWithoutResult(status -> {
            if (!processed.firstTime("notifications.payments", event.eventId())) {
                return;
            }
            Map<String, String> values = new HashMap<>();
            event.payload().forEach((k, v) -> values.put(k, v == null ? null : v.toString()));
            values.put("biller_name", billers.name(UUID.fromString(event.payloadString("biller_id"))));
            notifications.notify(UUID.fromString(event.payloadString("user_id")), template, values, event.type() + ":" + event.aggregateId());
        });
    }

    /** The customer hears when staff or the biller reply in the shared thread, and when it is resolved. */
    @KafkaListener(topics = Outbox.DISPUTE_EVENTS, groupId = "notifications")
    public void onDisputeEvent(String json) {
        EventEnvelope event = EventEnvelope.fromJson(json);
        boolean replyFromOthers = event.type().equals("DisputeCommented") && !"CUSTOMER".equals(event.payloadString("author_role"));
        if (!replyFromOthers && !event.type().equals("DisputeResolved")) {
            return;
        }
        transaction.executeWithoutResult(status -> {
            if (!processed.firstTime("notifications.disputes", event.eventId())) {
                return;
            }
            Map<String, String> values = new HashMap<>();
            event.payload().forEach((k, v) -> values.put(k, v == null ? null : v.toString()));
            notifications.notify(UUID.fromString(event.payloadString("user_id")),
                    replyFromOthers ? "DISPUTE_REPLY" : "DISPUTE_RESOLVED", values, event.type() + ":" + event.eventId());
        });
    }

    @KafkaListener(topics = Outbox.BILLING_EVENTS, groupId = "notifications")
    public void onBillingEvent(String json) {
        EventEnvelope event = EventEnvelope.fromJson(json);
        transaction.executeWithoutResult(status -> {
            if (!processed.firstTime("notifications.billing", event.eventId())) {
                return;
            }
            UUID billId = UUID.fromString(event.payloadString("bill_id"));
            switch (event.type()) {
                case "BillFetched" -> reminders.plan(billId, UUID.fromString(event.payloadString("user_id")),
                        LocalDate.parse(event.payloadString("due_date")), event.payloadString("status"));
                case "BillPaid" -> reminders.cancel(billId);
                default -> {
                }
            }
        });
    }
}
