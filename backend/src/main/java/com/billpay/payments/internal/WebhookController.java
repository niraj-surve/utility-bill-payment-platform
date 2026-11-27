package com.billpay.payments.internal;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /api/v1/webhooks/gateway/razorpay: public (no bearer token), protected by the signature.
 * The body is taken as raw bytes, because the signature covers the exact bytes Razorpay sent;
 * parsing and re-serialising JSON first would change them.
 */
@RestController
class WebhookController {

    private final WebhookService webhooks;

    WebhookController(WebhookService webhooks) {
        this.webhooks = webhooks;
    }

    @PostMapping("/api/v1/webhooks/gateway/razorpay")
    ResponseEntity<Map<String, String>> receive(@RequestBody byte[] body,
            @RequestHeader(name = "X-Razorpay-Signature", required = false) String signature,
            @RequestHeader(name = "X-Razorpay-Event-Id", required = false) String eventId) {
        boolean isNew = webhooks.receive(body, signature, eventId);
        return ResponseEntity.ok(Map.of("status", isNew ? "received" : "duplicate"));
    }
}
