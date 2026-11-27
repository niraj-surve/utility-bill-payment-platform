package com.billpay.mockbillers.electricity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The mock electricity company (FR-MB-1): JSON over REST, an API key, fast answers and an
 * occasional 503. Its field names (consumerNo, amountDue, ...) are its own, not the platform's,
 * so the platform's adapter has real translating to do, as it would with a real biller.
 * <p>
 * Payments (POST /payments, GET /payments/{reference}) are added in phase 2.
 */
@RestController
@RequestMapping("/electricity")
class ElectricityController {

    private final ElectricityAccounts accounts;
    private final ElectricityProperties properties;

    ElectricityController(ElectricityAccounts accounts, ElectricityProperties properties) {
        this.accounts = accounts;
        this.properties = properties;
    }

    /** GET /electricity/bills?consumer_number=1000000001: the customer's current bill. */
    @GetMapping("/bills")
    ResponseEntity<?> bill(@RequestHeader(name = "X-Api-Key", required = false) String apiKey,
            @RequestParam(name = "consumer_number", required = false) String consumerNumber) {
        if (!validKey(apiKey)) {
            return error(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY", "Missing or wrong X-Api-Key");
        }
        if (ThreadLocalRandom.current().nextDouble() < properties.outageRate()) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "TEMPORARILY_UNAVAILABLE", "Billing system busy, retry later");
        }
        if (consumerNumber == null || !consumerNumber.matches("\\d{10}")) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_CONSUMER_NUMBER", "Consumer number must be 10 digits");
        }
        return accounts.currentBill(consumerNumber)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "CONSUMER_NOT_FOUND", "No such consumer"));
    }

    /** Compares in constant time, so the key cannot be guessed from how fast a wrong one fails. */
    private boolean validKey(String apiKey) {
        return apiKey != null && MessageDigest.isEqual(
                apiKey.getBytes(StandardCharsets.UTF_8), properties.apiKey().getBytes(StandardCharsets.UTF_8));
    }

    /** The electricity company's own error format: {"errorCode": "...", "message": "..."}. */
    private static ResponseEntity<?> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(Map.of("errorCode", code, "message", message));
    }
}
