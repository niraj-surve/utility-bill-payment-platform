package com.billpay.mockbillers.broadband;

import com.billpay.mockbillers.admin.Behaviours;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * The mock broadband company (FR-MB-1): JSON with its own field names, rate limited (429 with
 * Retry-After), and payment confirmation that arrives later by a signed callback to the platform.
 */
@RestController
@RequestMapping("/broadband")
class BroadbandController {

    private static final Logger log = LoggerFactory.getLogger(BroadbandController.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final String NAME = "broadband";

    /** The broadband company's own snake_case request: {"account_ref", "amount": {"value"}, "merchant_ref"}. */
    record PayRequest(String accountRef, Map<String, String> amount, String merchantRef) {

        @SuppressWarnings("unchecked")
        static PayRequest from(Map<String, Object> body) {
            return new PayRequest((String) body.get("account_ref"), (Map<String, String>) body.get("amount"),
                    (String) body.get("merchant_ref"));
        }
    }

    record Txn(String txnId, String merchantRef, String accountRef, BigDecimal amount, String state, Instant createdAt) {
    }

    private record Customer(String holder, String plan, String outstanding, int dueInDays) {
    }

    private static final Map<String, Customer> CUSTOMERS = Map.of(
            "BB10000001", new Customer("Asha Rao", "Fibre 100", "799.00", 9),
            "BB10000002", new Customer("Meera Iyer", "Fibre 300", "1299.00", 4));

    private final Map<String, Txn> byMerchantRef = new ConcurrentHashMap<>();
    private final Map<String, String> paidAccounts = new ConcurrentHashMap<>();
    private final Map<Long, AtomicInteger> requestsPerSecond = new ConcurrentHashMap<>();
    private final ScheduledExecutorService callbacks = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final AtomicInteger txnSequence = new AtomicInteger(9000);

    private final Behaviours behaviours;
    private final Clock clock;
    private final String apiKey;
    private final int ratePerSecond;
    private final String callbackUrl;
    private final String callbackSecret;
    private final long callbackDelayMillis;

    BroadbandController(Behaviours behaviours, Clock clock,
            @Value("${mock.broadband.api-key}") String apiKey,
            @Value("${mock.broadband.rate-per-second:5}") int ratePerSecond,
            @Value("${mock.broadband.callback-url:}") String callbackUrl,
            @Value("${mock.broadband.callback-secret}") String callbackSecret,
            @Value("${mock.broadband.callback-delay-ms:3000}") long callbackDelayMillis) {
        this.behaviours = behaviours;
        this.clock = clock;
        this.apiKey = apiKey;
        this.ratePerSecond = ratePerSecond;
        this.callbackUrl = callbackUrl;
        this.callbackSecret = callbackSecret;
        this.callbackDelayMillis = callbackDelayMillis;
    }

    @GetMapping("/accounts/{accountRef}/invoice")
    ResponseEntity<?> invoice(@RequestHeader(name = "Authorization", required = false) String auth, @PathVariable String accountRef) {
        ResponseEntity<?> refused = guard(auth);
        if (refused != null) {
            return refused;
        }
        Customer c = CUSTOMERS.get(accountRef);
        if (c == null) {
            return error(HttpStatus.NOT_FOUND, "account_not_found");
        }
        LocalDate due = LocalDate.now(clock).plusDays(c.dueInDays());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("account_ref", accountRef);
        body.put("holder", c.holder());
        body.put("plan", c.plan());
        body.put("invoice_id", "INV-" + accountRef.substring(2) + "-" + due.getMonthValue());
        body.put("invoice_date", due.minusDays(15).toString());
        body.put("due_on", due.toString());
        body.put("outstanding", Map.of("value", c.outstanding(), "currency", "INR"));
        body.put("state", paidAccounts.containsKey(accountRef) ? "SETTLED" : "OPEN");
        return ResponseEntity.ok(body);
    }

    /** Accepted as PENDING at once; the result is sent to the platform's callback a few seconds later. */
    @PostMapping("/payments")
    ResponseEntity<?> pay(@RequestHeader(name = "Authorization", required = false) String auth,
            @RequestBody Map<String, Object> body) {
        PayRequest request = PayRequest.from(body);
        ResponseEntity<?> refused = guard(auth);
        if (refused != null) {
            return refused;
        }
        Txn existing = byMerchantRef.get(request.merchantRef());
        if (existing != null) {
            if (behaviours.current(NAME) == Behaviours.Mode.DUPLICATE_REFERENCE) {
                return error(HttpStatus.CONFLICT, "duplicate_merchant_ref");
            }
            return ResponseEntity.accepted().body(view(existing));
        }
        Customer c = CUSTOMERS.get(request.accountRef());
        if (c == null) {
            return error(HttpStatus.NOT_FOUND, "account_not_found");
        }
        BigDecimal amount = new BigDecimal(request.amount().get("value"));
        boolean succeeds = behaviours.current(NAME) != Behaviours.Mode.REJECT
                && amount.compareTo(new BigDecimal(c.outstanding())) == 0 && !paidAccounts.containsKey(request.accountRef());
        Txn txn = new Txn("TXN" + txnSequence.incrementAndGet(), request.merchantRef(), request.accountRef(), amount,
                "PENDING", clock.instant());
        byMerchantRef.put(txn.merchantRef(), txn);
        callbacks.schedule(() -> settle(txn, succeeds), callbackDelayMillis, TimeUnit.MILLISECONDS);
        return ResponseEntity.accepted().body(view(txn));
    }

    @GetMapping("/payments")
    ResponseEntity<?> status(@RequestHeader(name = "Authorization", required = false) String auth,
            @RequestParam("merchant_ref") String merchantRef) {
        ResponseEntity<?> refused = guard(auth);
        if (refused != null) {
            return refused;
        }
        return Optional.ofNullable(byMerchantRef.get(merchantRef))
                .<ResponseEntity<?>>map(t -> ResponseEntity.ok(view(t)))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "txn_not_found"));
    }

    private void settle(Txn txn, boolean succeeds) {
        Txn settled = new Txn(txn.txnId(), txn.merchantRef(), txn.accountRef(), txn.amount(), succeeds ? "SUCCESS" : "FAILED", txn.createdAt());
        byMerchantRef.put(txn.merchantRef(), settled);
        if (succeeds) {
            paidAccounts.put(txn.accountRef(), txn.merchantRef());
        }
        if (callbackUrl.isBlank()) {
            return;
        }
        try {
            byte[] body = JSON.writeValueAsBytes(view(settled));
            HttpRequest request = HttpRequest.newBuilder(URI.create(callbackUrl))
                    .header("Content-Type", "application/json")
                    .header("X-Broadband-Signature", hmac(body))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .timeout(Duration.ofSeconds(5))
                    .build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            log.info("Broadband callback for {} answered {}", txn.merchantRef(), response.statusCode());
        } catch (Exception e) {
            log.warn("Broadband callback for {} failed: {} (the platform can still ask for the status)", txn.merchantRef(), e.toString());
        }
    }

    private Map<String, Object> view(Txn t) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("txn_id", t.txnId());
        body.put("merchant_ref", t.merchantRef());
        body.put("account_ref", t.accountRef());
        body.put("amount", Map.of("value", t.amount().toPlainString(), "currency", "INR"));
        body.put("state", t.state());
        return body;
    }

    /** "Authorization: Bearer key", the downtime window and the rate limit. */
    private ResponseEntity<?> guard(String auth) {
        String expected = "Bearer " + apiKey;
        if (auth == null || !MessageDigest.isEqual(auth.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8))) {
            return error(HttpStatus.UNAUTHORIZED, "unauthorized");
        }
        Behaviours.Mode mode = behaviours.current(NAME);
        if (mode == Behaviours.Mode.DOWN) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "service_unavailable");
        }
        if (mode == Behaviours.Mode.TIMEOUT) {
            Behaviours.stall();
            return error(HttpStatus.GATEWAY_TIMEOUT, "timeout");
        }
        long second = clock.instant().getEpochSecond();
        requestsPerSecond.keySet().removeIf(s -> s < second - 5);
        if (requestsPerSecond.computeIfAbsent(second, s -> new AtomicInteger()).incrementAndGet() > ratePerSecond) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "1")
                    .body(Map.of("error", "rate_limited"));
        }
        return null;
    }

    private String hmac(byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(callbackSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(body));
    }

    private static ResponseEntity<?> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).body(Map.of("error", code));
    }
}
