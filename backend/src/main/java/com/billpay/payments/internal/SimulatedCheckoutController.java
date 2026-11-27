package com.billpay.payments.internal;

import com.billpay.gateway.GatewayClient;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The simulated checkout, only when no Razorpay keys are configured: "pays" (or fails) the
 * caller's own order by sending a Razorpay-shaped webhook signed like Razorpay would, through the
 * normal webhook path, signature check included. With real keys this answers 404.
 */
@RestController
@PreAuthorize("hasRole('CUSTOMER')")
class SimulatedCheckoutController {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final GatewayClient gateway;
    private final WebhookService webhooks;
    private final GatewayOrderRepository orders;
    private final PaymentRepository payments;
    private final Clock clock;

    SimulatedCheckoutController(GatewayClient gateway, WebhookService webhooks, GatewayOrderRepository orders,
            PaymentRepository payments, Clock clock) {
        this.gateway = gateway;
        this.webhooks = webhooks;
        this.orders = orders;
        this.payments = payments;
        this.clock = clock;
    }

    @PostMapping("/api/v1/dev/gateway/orders/{orderId}/pay")
    ResponseEntity<Map<String, String>> pay(@AuthenticationPrincipal Jwt caller, @PathVariable String orderId,
            @RequestParam(defaultValue = "success") String outcome) {
        GatewayOrderRepository.GatewayOrder order = orders.findByOrderId(orderId)
                .filter(o -> gateway.isSimulated())
                .filter(o -> payments.findOwned(o.paymentId(), UUID.fromString(caller.getSubject())).isPresent())
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such order."));

        boolean success = !"failure".equals(outcome);
        String gatewayPaymentId = "pay_sim_" + HexFormat.of().formatHex(randomBytes());
        Map<String, Object> paymentEntity = success
                ? Map.of("id", gatewayPaymentId, "entity", "payment", "amount", order.amountPaise(), "currency", "INR",
                        "status", "captured", "order_id", orderId, "method", "upi")
                : Map.of("id", gatewayPaymentId, "entity", "payment", "amount", order.amountPaise(), "currency", "INR",
                        "status", "failed", "order_id", orderId, "method", "upi",
                        "error_description", "The payment was declined by the bank (simulated).");
        Map<String, Object> event = Map.of(
                "entity", "event",
                "event", success ? "order.paid" : "payment.failed",
                "payload", success
                        ? Map.of("payment", Map.of("entity", paymentEntity),
                                "order", Map.of("entity", Map.of("id", orderId, "amount", order.amountPaise(),
                                        "amount_paid", order.amountPaise(), "status", "paid", "receipt", order.paymentId().toString())))
                        : Map.of("payment", Map.of("entity", paymentEntity)),
                "created_at", clock.instant().getEpochSecond());

        byte[] body = JSON.writeValueAsString(event).getBytes(StandardCharsets.UTF_8);
        webhooks.receive(body, gateway.signAsSimulator(body), "evt_sim_" + HexFormat.of().formatHex(randomBytes()));
        return ResponseEntity.accepted().body(Map.of("razorpay_payment_id", gatewayPaymentId, "razorpay_order_id", orderId,
                "razorpay_signature", gateway.signAsSimulator((orderId + "|" + gatewayPaymentId).getBytes(StandardCharsets.UTF_8))));
    }

    private static byte[] randomBytes() {
        byte[] bytes = new byte[7];
        ThreadLocalRandom.current().nextBytes(bytes);
        return bytes;
    }
}
