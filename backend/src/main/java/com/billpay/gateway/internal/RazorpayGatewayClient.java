package com.billpay.gateway.internal;

import com.billpay.gateway.GatewayClient;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Razorpay in test mode (ADR-012): a thin REST client, no SDK. Orders are created with Basic auth
 * (key id and key secret); the amount is in paise and the receipt is our payment id.
 */
class RazorpayGatewayClient implements GatewayClient {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RazorpayProperties properties;
    private final RestClient http;

    RazorpayGatewayClient(RazorpayProperties properties) {
        this.properties = properties;
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        requests.setReadTimeout(Duration.ofSeconds(5));
        this.http = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requests)
                .defaultHeaders(headers -> headers.setBasicAuth(properties.keyId(), properties.keySecret(), StandardCharsets.UTF_8))
                .build();
    }

    @Override
    public GatewayOrder createOrder(UUID paymentId, BigDecimal total) {
        long paise = GatewayClient.toPaise(total);
        try {
            String body = http.post().uri("/orders")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("amount", paise, "currency", "INR", "receipt", paymentId.toString(),
                            "notes", Map.of("payment_id", paymentId.toString())))
                    .retrieve()
                    .body(String.class);
            JsonNode order = JSON.readTree(body);
            return new GatewayOrder(order.get("id").asString(), properties.keyId(), paise);
        } catch (RuntimeException e) {   // HTTP errors (RestClientException) and unreadable answers
            throw new GatewayUnavailableException("Razorpay order could not be created", e);
        }
    }

    /** POST /payments/{id}/refund in paise; the receipt carries our refund id for de-duplication. */
    @Override
    public GatewayRefund refund(String gatewayPaymentId, BigDecimal amount, String idempotencyKey) {
        try {
            String body = http.post().uri("/payments/{id}/refund", gatewayPaymentId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Refund-Idempotency", idempotencyKey)
                    .body(Map.of("amount", GatewayClient.toPaise(amount), "speed", "normal",
                            "receipt", idempotencyKey, "notes", Map.of("refund_id", idempotencyKey)))
                    .retrieve()
                    .body(String.class);
            JsonNode refund = JSON.readTree(body);
            return new GatewayRefund(refund.get("id").asString(), "processed".equals(refund.path("status").asString("")));
        } catch (RuntimeException e) {
            throw new GatewayUnavailableException("Razorpay refund could not be created", e);
        }
    }

    @Override
    public boolean verifyCheckoutSignature(String orderId, String gatewayPaymentId, String signature) {
        byte[] data = (orderId + "|" + gatewayPaymentId).getBytes(StandardCharsets.UTF_8);
        return Hmac.matches(data, properties.keySecret(), signature);
    }

    @Override
    public boolean verifyWebhook(byte[] rawBody, String signature) {
        return Hmac.matches(rawBody, properties.webhookSecret(), signature);
    }

    @Override
    public String keyId() {
        return properties.keyId();
    }

    @Override
    public boolean isSimulated() {
        return false;
    }

    @Override
    public String signAsSimulator(byte[] rawBody) {
        throw new UnsupportedOperationException("Only the simulator signs webhooks itself");
    }
}
