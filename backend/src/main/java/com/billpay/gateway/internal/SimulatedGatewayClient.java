package com.billpay.gateway.internal;

import com.billpay.gateway.GatewayClient;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A stand-in for Razorpay when no keys are configured (local runs, tests, demos without an
 * account). Orders get "order_sim_..." ids; the "checkout" is the dev endpoint that sends a
 * Razorpay-shaped webhook, signed with {@link #SECRET} and verified by exactly the same code as a
 * real one. Nothing here can move real money, and the dev endpoint exists only in this mode.
 */
class SimulatedGatewayClient implements GatewayClient {

    static final String KEY_ID = "sim_test_key";
    static final String SECRET = "simulated-gateway-secret";

    @Override
    public GatewayOrder createOrder(UUID paymentId, BigDecimal total) {
        byte[] random = new byte[7];
        ThreadLocalRandom.current().nextBytes(random);
        return new GatewayOrder("order_sim_" + HexFormat.of().formatHex(random), KEY_ID, GatewayClient.toPaise(total));
    }

    /** The simulator refunds at once. */
    @Override
    public GatewayRefund refund(String gatewayPaymentId, BigDecimal amount, String idempotencyKey) {
        return new GatewayRefund("rfnd_sim_" + idempotencyKey.replace("-", "").substring(0, 14), true);
    }

    @Override
    public boolean verifyCheckoutSignature(String orderId, String gatewayPaymentId, String signature) {
        return Hmac.matches((orderId + "|" + gatewayPaymentId).getBytes(StandardCharsets.UTF_8), SECRET, signature);
    }

    @Override
    public boolean verifyWebhook(byte[] rawBody, String signature) {
        return Hmac.matches(rawBody, SECRET, signature);
    }

    @Override
    public String keyId() {
        return KEY_ID;
    }

    @Override
    public boolean isSimulated() {
        return true;
    }

    @Override
    public String signAsSimulator(byte[] rawBody) {
        return Hmac.sha256Hex(rawBody, SECRET);
    }
}
