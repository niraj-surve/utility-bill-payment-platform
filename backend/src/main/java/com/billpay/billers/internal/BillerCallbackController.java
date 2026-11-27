package com.billpay.billers.internal;

import com.billpay.billers.BillerCallbackReceived;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * POST /api/v1/webhooks/billers/broadband: the broadband company says a payment has a result.
 * Public, protected by an HMAC-SHA256 signature of the raw body. The content is not trusted as the
 * outcome: it only triggers an immediate status check of that reference.
 */
@RestController
class BillerCallbackController {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final BillerConnectionProperties properties;
    private final BillerRepository billers;
    private final ApplicationEventPublisher events;

    BillerCallbackController(BillerConnectionProperties properties, BillerRepository billers, ApplicationEventPublisher events) {
        this.properties = properties;
        this.billers = billers;
        this.events = events;
    }

    @PostMapping("/api/v1/webhooks/billers/broadband")
    ResponseEntity<Map<String, String>> broadband(@RequestBody byte[] body,
            @RequestHeader(name = "X-Broadband-Signature", required = false) String signature) {
        BillerConnectionProperties.Connection connection = properties.connections().get(BroadbandAdapter.CODE);
        if (connection == null || connection.callbackSecret() == null || !valid(body, connection.callbackSecret(), signature)) {
            throw new ApiException(ErrorCode.INVALID_WEBHOOK_SIGNATURE, "Signature check failed.");
        }
        JsonNode node = JSON.readTree(body);
        String reference = node.path("merchant_ref").asString(null);
        if (reference != null) {
            billers.findAll(null).stream().filter(b -> b.code().equals(BroadbandAdapter.CODE)).findFirst()
                    .ifPresent(b -> events.publishEvent(new BillerCallbackReceived(b.id(), reference)));
        }
        return ResponseEntity.ok(Map.of("status", "received"));
    }

    private static boolean valid(byte[] body, String secret, String signature) {
        if (signature == null) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] expected = HexFormat.of().formatHex(mac.doFinal(body)).getBytes(StandardCharsets.UTF_8);
            return MessageDigest.isEqual(expected, signature.strip().toLowerCase().getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            return false;
        }
    }
}
