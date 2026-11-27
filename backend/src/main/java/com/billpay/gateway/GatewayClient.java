package com.billpay.gateway;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The payment gateway, as the rest of the platform sees it (ADR-012: a thin Razorpay client behind
 * an interface). Two implementations: Razorpay in test mode when keys are configured, and a local
 * simulator otherwise, so the whole flow runs on a laptop without a Razorpay account.
 */
public interface GatewayClient {

    /** The order the browser's checkout pays. */
    record GatewayOrder(String orderId, String keyId, long amountPaise) {
    }

    /**
     * Creates an order for exactly {@code total} rupees. {@code paymentId} is sent as the receipt,
     * so every order points back to its payment.
     *
     * @throws GatewayUnavailableException when the gateway cannot be reached
     */
    GatewayOrder createOrder(UUID paymentId, BigDecimal total);

    /** A refund as the gateway reports it. {@code processed} means the money is already on its way back. */
    record GatewayRefund(String refundId, boolean processed) {
    }

    /**
     * Refunds {@code amount} of a captured gateway payment. {@code idempotencyKey} is our refund id:
     * sending the same refund again does not refund twice.
     *
     * @throws GatewayUnavailableException when the gateway cannot be reached or refuses
     */
    GatewayRefund refund(String gatewayPaymentId, BigDecimal amount, String idempotencyKey);

    /** Checks the signature the checkout returns: HMAC-SHA256 of "orderId|paymentId" with the key secret. */
    boolean verifyCheckoutSignature(String orderId, String gatewayPaymentId, String signature);

    /** Checks a webhook: HMAC-SHA256 of the raw body with the webhook secret, compared in constant time. */
    boolean verifyWebhook(byte[] rawBody, String signature);

    /** The public key id the browser checkout needs (never the secret). */
    String keyId();

    /** True when this is the local simulator, which enables the dev-only "pay this order" endpoint. */
    boolean isSimulated();

    /** Simulator only: signs a webhook body the way Razorpay would. The real client refuses. */
    String signAsSimulator(byte[] rawBody);

    /** Rupees to paise, exactly: 1863.45 becomes 186345. */
    static long toPaise(BigDecimal rupees) {
        return rupees.movePointRight(2).longValueExact();
    }

    class GatewayUnavailableException extends RuntimeException {
        public GatewayUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
