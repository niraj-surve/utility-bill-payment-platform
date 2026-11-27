package com.billpay.mockbillers.electricity;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import com.billpay.mockbillers.admin.Behaviours;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The mock electricity company (FR-MB-1): JSON over REST, an API key, fast answers and an
 * occasional 503. Its field names (consumerNo, amountDue, ...) are its own, not the platform's,
 * so the platform's adapter has real translating to do, as it would with a real biller.
 * <p>
 * Payments are stored by the caller's reference, so a retry never pays twice (FR-MB-3).
 */
@RestController
@RequestMapping("/electricity")
class ElectricityController {

    static final String NAME = "electricity";

    private final ElectricityAccounts accounts;
    private final ElectricityPayments payments;
    private final ElectricityProperties properties;
    private final Behaviours behaviours;

    ElectricityController(ElectricityAccounts accounts, ElectricityPayments payments, ElectricityProperties properties,
            Behaviours behaviours) {
        this.accounts = accounts;
        this.payments = payments;
        this.properties = properties;
        this.behaviours = behaviours;
    }

    record PayRequest(String consumerNo, BigDecimal amount, String reference) {
    }

    /** GET /electricity/bills?consumer_number=1000000001: the customer's current bill. */
    @GetMapping("/bills")
    ResponseEntity<?> bill(@RequestHeader(name = "X-Api-Key", required = false) String apiKey,
            @RequestParam(name = "consumer_number", required = false) String consumerNumber) {
        if (!validKey(apiKey)) {
            return error(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY", "Missing or wrong X-Api-Key");
        }
        Behaviours.Mode mode = behaviours.current(NAME);
        if (mode == Behaviours.Mode.DOWN || ThreadLocalRandom.current().nextDouble() < properties.outageRate()) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "TEMPORARILY_UNAVAILABLE", "Billing system busy, retry later");
        }
        if (mode == Behaviours.Mode.TIMEOUT) {
            Behaviours.stall();
        }
        if (consumerNumber == null || !consumerNumber.matches("\\d{10}")) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_CONSUMER_NUMBER", "Consumer number must be 10 digits");
        }
        return accounts.currentBill(consumerNumber)
                .map(bill -> payments.isPaid(consumerNumber)
                        ? new ElectricityAccounts.Bill(bill.consumerNo(), bill.customerName(), bill.billNo(), bill.billDate(),
                                bill.dueDate(), bill.amountDue(), "PAID", false)
                        : bill)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "CONSUMER_NOT_FOUND", "No such consumer"));
    }

    /**
     * POST /electricity/payments: pay a bill. 200 ACCEPTED with a receipt number, or 4xx with the
     * reason. A 503 TEMPORARILY_UNAVAILABLE is sent before anything is processed.
     */
    @PostMapping("/payments")
    ResponseEntity<?> pay(@RequestHeader(name = "X-Api-Key", required = false) String apiKey,
            @RequestBody PayRequest request) {
        if (!validKey(apiKey)) {
            return error(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY", "Missing or wrong X-Api-Key");
        }
        Behaviours.Mode mode = behaviours.current(NAME);
        if (mode == Behaviours.Mode.DOWN || ThreadLocalRandom.current().nextDouble() < properties.outageRate()) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "TEMPORARILY_UNAVAILABLE", "Billing system busy, retry later");
        }
        if (mode == Behaviours.Mode.TIMEOUT) {
            Behaviours.stall();
            return error(HttpStatus.GATEWAY_TIMEOUT, "TIMEOUT", "Took too long");
        }
        if (mode == Behaviours.Mode.REJECT) {
            return error(HttpStatus.UNPROCESSABLE_CONTENT, "REJECTED_BY_BILLER", "Payment refused (injected)");
        }
        if (mode == Behaviours.Mode.DUPLICATE_REFERENCE && request.reference() != null && payments.find(request.reference()).isPresent()) {
            return error(HttpStatus.CONFLICT, "DUPLICATE_REFERENCE", "Reference already used");
        }
        if (request.reference() == null || request.consumerNo() == null || request.amount() == null) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "consumerNo, amount and reference are required");
        }
        var outcome = payments.pay(request.consumerNo(), request.amount(), request.reference());
        if (mode == Behaviours.Mode.TIMEOUT_AFTER_ACCEPT) {
            Behaviours.stall();   // the payment IS taken; the caller just never hears in time
        }
        return switch (outcome) {
            case ElectricityPayments.Outcome.Accepted accepted -> ResponseEntity.ok(accepted.payment());
            case ElectricityPayments.Outcome.Refused refused -> error(
                    "CONSUMER_NOT_FOUND".equals(refused.errorCode()) ? HttpStatus.NOT_FOUND : HttpStatus.UNPROCESSABLE_CONTENT,
                    refused.errorCode(), refused.message());
        };
    }

    /** GET /electricity/payments/{reference}: did the company take this payment? */
    @GetMapping("/payments/{reference}")
    ResponseEntity<?> payment(@RequestHeader(name = "X-Api-Key", required = false) String apiKey,
            @PathVariable String reference) {
        if (!validKey(apiKey)) {
            return error(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY", "Missing or wrong X-Api-Key");
        }
        return payments.find(reference)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "No payment with this reference"));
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
