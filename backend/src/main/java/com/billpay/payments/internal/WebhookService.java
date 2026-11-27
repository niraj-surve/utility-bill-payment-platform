package com.billpay.payments.internal;

import com.billpay.gateway.GatewayClient;
import com.billpay.payments.PaymentState;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Razorpay webhooks (ADR-014): verified on the raw body, deduplicated by event id, answered 2xx as
 * soon as they are stored, processed afterwards, and only ever moving payments forward.
 */
@Service
class WebhookService {

    private static final Logger log = LoggerFactory.getLogger(WebhookService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Published when an event is stored; processing starts after the storing transaction commits. */
    record EventStored(UUID id) {
    }

    private final GatewayClient gateway;
    private final GatewayEventRepository events;
    private final GatewayOrderRepository orders;
    private final RefundRepository refunds;
    private final RefundHandler refundHandler;
    private final PaymentStateMachine machine;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher publisher;
    private final Clock clock;

    WebhookService(GatewayClient gateway, GatewayEventRepository events, GatewayOrderRepository orders,
            RefundRepository refunds, RefundHandler refundHandler, PaymentStateMachine machine,
            TransactionTemplate transaction, ApplicationEventPublisher publisher, Clock clock) {
        this.gateway = gateway;
        this.events = events;
        this.orders = orders;
        this.refunds = refunds;
        this.refundHandler = refundHandler;
        this.machine = machine;
        this.transaction = transaction;
        this.publisher = publisher;
        this.clock = clock;
    }

    /** Step 1-3: verify, store once, return. Returns true when the event was new. */
    boolean receive(byte[] rawBody, String signature, String eventIdHeader) {
        if (!gateway.verifyWebhook(rawBody, signature)) {
            throw new ApiException(ErrorCode.INVALID_WEBHOOK_SIGNATURE, "Signature check failed.");   // nothing stored
        }
        JsonNode root = JSON.readTree(rawBody);
        String type = root.path("event").asString("unknown");
        String orderId = orderIdOf(root);
        // Razorpay always sends x-razorpay-event-id; a hash of the body is a safe fallback for the same purpose.
        String eventId = eventIdHeader != null && !eventIdHeader.isBlank() ? eventIdHeader : "sha256:" + sha256(rawBody);

        Boolean stored = transaction.execute(status -> events.insertIfNew(eventId, type, orderId,
                        new String(rawBody, StandardCharsets.UTF_8))
                .map(id -> {
                    publisher.publishEvent(new EventStored(id));
                    return true;
                })
                .orElse(false));
        if (!Boolean.TRUE.equals(stored)) {
            log.info("Webhook {} ({}) already received; ignored", eventId, type);
        }
        return Boolean.TRUE.equals(stored);
    }

    /** Step 4, after the response: process the stored event on its own thread. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onStored(EventStored stored) {
        process(stored.id());
    }

    /** Safety net: events stored but never processed (for example the app stopped mid-way). */
    @Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT30S")
    void sweep() {
        events.unprocessedBefore(clock.instant().minus(Duration.ofSeconds(20))).forEach(this::process);
    }

    void process(UUID eventRowId) {
        transaction.executeWithoutResult(status -> events.lockUnprocessed(eventRowId).ifPresent(event -> {
            String outcome = apply(event);
            events.markProcessed(event.id(), outcome, clock.instant());
        }));
    }

    private String apply(GatewayEventRepository.GatewayEvent event) {
        JsonNode root = JSON.readTree(event.payload());
        if (event.type().startsWith("refund.")) {
            return applyRefund(event.type(), root);
        }
        String orderId = orderIdOf(root);
        if (orderId == null) {
            return "IGNORED_NO_ORDER";
        }
        GatewayOrderRepository.GatewayOrder order = orders.findByOrderId(orderId).orElse(null);
        if (order == null) {
            log.warn("Webhook {} for unknown order {}", event.eventId(), orderId);
            return "IGNORED_UNKNOWN_ORDER";
        }
        JsonNode paymentEntity = root.path("payload").path("payment").path("entity");
        String gatewayPaymentId = paymentEntity.path("id").asString(null);

        return switch (event.type()) {
            case "order.paid", "payment.captured" -> {
                long paid = paymentEntity.path("amount").asLong(-1);
                if (paid != order.amountPaise()) {
                    log.error("Payment {}: gateway says {} paise were paid, the order was for {}", order.paymentId(), paid, order.amountPaise());
                    yield "AMOUNT_MISMATCH";
                }
                orders.markStatus(orderId, "PAID", gatewayPaymentId);
                PaymentStateMachine.Outcome moved = machine.move(order.paymentId(), PaymentState.INITIATED,
                        PaymentState.GATEWAY_PAID, "Gateway confirmed payment " + gatewayPaymentId, "WEBHOOK");
                if (moved == PaymentStateMachine.Outcome.NOT_ALLOWED) {
                    log.error("Payment {} was paid at the gateway but is no longer INITIATED; needs a refund", order.paymentId());
                    yield "PAID_AFTER_FAILED";
                }
                yield moved.name();
            }
            case "payment.failed" -> {
                orders.markStatus(orderId, "FAILED", gatewayPaymentId);
                String reason = paymentEntity.path("error_description").asString("Payment failed at the gateway");
                yield machine.move(order.paymentId(), PaymentState.INITIATED, PaymentState.FAILED, reason, "WEBHOOK").name();
            }
            default -> "IGNORED_TYPE";   // e.g. payment.authorized: captured automatically, wait for capture
        };
    }

    /** refund.processed settles the refund (transition 10); refund.failed sends it to an operator (11). */
    private String applyRefund(String type, JsonNode root) {
        String refundId = root.path("payload").path("refund").path("entity").path("id").asString(null);
        RefundRepository.Refund refund = refundId == null ? null : refunds.findByRazorpayId(refundId).orElse(null);
        if (refund == null) {
            return "IGNORED_UNKNOWN_REFUND";
        }
        return switch (type) {
            case "refund.processed" -> refundHandler.settle(refund, "Gateway webhook: refund processed", "WEBHOOK").name();
            case "refund.failed" -> refundHandler.fail(refund, "Gateway webhook: refund failed").name();
            default -> "IGNORED_TYPE";
        };
    }

    private static String orderIdOf(JsonNode root) {
        JsonNode payload = root.path("payload");
        String fromOrder = payload.path("order").path("entity").path("id").asString(null);
        return fromOrder != null ? fromOrder : payload.path("payment").path("entity").path("order_id").asString(null);
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
