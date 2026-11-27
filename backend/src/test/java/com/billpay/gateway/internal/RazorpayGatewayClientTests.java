package com.billpay.gateway.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.billpay.gateway.GatewayClient;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The Razorpay client against a fake Razorpay (Java's built-in HTTP server), plus signature checks. */
class RazorpayGatewayClientTests {

    HttpServer server;
    final AtomicReference<String> seenAuth = new AtomicReference<>();
    final AtomicReference<String> seenBody = new AtomicReference<>();

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void createsAnOrderInPaiseWithOurPaymentIdAsReceipt() throws Exception {
        RazorpayGatewayClient client = clientAnswering(200, """
                {"id":"order_Nx1","entity":"order","amount":186345,"currency":"INR","status":"created"}""");
        UUID paymentId = UUID.randomUUID();

        GatewayClient.GatewayOrder order = client.createOrder(paymentId, new BigDecimal("1863.45"));

        assertThat(order.orderId()).isEqualTo("order_Nx1");
        assertThat(order.keyId()).isEqualTo("rzp_test_abc");
        assertThat(order.amountPaise()).isEqualTo(186345);
        assertThat(seenBody.get()).contains("\"amount\":186345").contains("\"currency\":\"INR\"")
                .contains("\"receipt\":\"" + paymentId + "\"");
        assertThat(seenAuth.get()).isEqualTo("Basic " + Base64.getEncoder()
                .encodeToString("rzp_test_abc:key-secret".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aGatewayErrorBecomesGatewayUnavailable() throws Exception {
        RazorpayGatewayClient client = clientAnswering(500, "{\"error\":{}}");

        assertThatThrownBy(() -> client.createOrder(UUID.randomUUID(), new BigDecimal("10.00")))
                .isInstanceOf(GatewayClient.GatewayUnavailableException.class);
    }

    @Test
    void webhookSignatureIsHmacOfTheRawBody() {
        RazorpayGatewayClient client = new RazorpayGatewayClient(properties("http://unused"));
        byte[] body = "{\"event\":\"order.paid\"}".getBytes(StandardCharsets.UTF_8);
        String good = Hmac.sha256Hex(body, "webhook-secret");

        assertThat(client.verifyWebhook(body, good)).isTrue();
        assertThat(client.verifyWebhook(body, good.replace(good.charAt(0), good.charAt(0) == 'a' ? 'b' : 'a'))).isFalse();
        assertThat(client.verifyWebhook("{\"event\":\"order.paid\" }".getBytes(StandardCharsets.UTF_8), good))
                .as("one extra space changes the body").isFalse();
        assertThat(client.verifyWebhook(body, null)).isFalse();
    }

    @Test
    void checkoutSignatureCoversOrderAndPaymentIds() {
        RazorpayGatewayClient client = new RazorpayGatewayClient(properties("http://unused"));
        String signature = Hmac.sha256Hex("order_1|pay_1".getBytes(StandardCharsets.UTF_8), "key-secret");

        assertThat(client.verifyCheckoutSignature("order_1", "pay_1", signature)).isTrue();
        assertThat(client.verifyCheckoutSignature("order_1", "pay_2", signature)).isFalse();
    }

    @Test
    void liveKeysAreRefused() {
        assertThatThrownBy(() -> new GatewayConfiguration().gatewayClient(
                new RazorpayProperties("rzp_live_abc", "s", "w", "http://x")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void withoutKeysTheSimulatorIsUsed() {
        assertThat(new GatewayConfiguration().gatewayClient(new RazorpayProperties("", null, null, "http://x"))
                .isSimulated()).isTrue();
    }

    private RazorpayGatewayClient clientAnswering(int status, String json) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/orders", exchange -> {
            seenAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            seenBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return new RazorpayGatewayClient(properties("http://127.0.0.1:" + server.getAddress().getPort() + "/v1"));
    }

    private static RazorpayProperties properties(String baseUrl) {
        return new RazorpayProperties("rzp_test_abc", "key-secret", "webhook-secret", baseUrl);
    }
}
