package com.billpay.billers.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.billpay.billers.BillerPayResult;
import com.billpay.billers.BillerStatusResult;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Paying the electricity biller: how every kind of answer (or silence) is classified. */
class ElectricityPaymentTests {

    final BillerCallExecutor executor = new BillerCallExecutor(new BillerConnectionProperties.Resilience(
            Duration.ofMillis(500), 50, 10, 10, Duration.ofSeconds(30), 5));
    final AtomicReference<String> seenBody = new AtomicReference<>();
    HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void acceptedWithTheBillersReceiptAndOurReference() {
        BillerPayResult result = pay(answering(200, """
                {"reference":"pay-1","consumerNo":"1000000001","amount":1845.00,"receiptNo":"ER-100001","status":"ACCEPTED"}""", 0));

        assertThat(result).isEqualTo(new BillerPayResult.Accepted("ER-100001"));
        assertThat(seenBody.get()).contains("\"reference\":\"pay-1\"").contains("\"amount\":1845.00");
    }

    @Test
    void aReasonedRefusalIsRejected() {
        assertThat(pay(answering(422, "{\"errorCode\":\"AMOUNT_MISMATCH\",\"message\":\"x\"}", 0)))
                .isEqualTo(new BillerPayResult.Rejected("AMOUNT_MISMATCH"));
    }

    @Test
    void busyRetryLaterIsKnownNotProcessed() {
        assertThat(pay(answering(503, "{\"errorCode\":\"TEMPORARILY_UNAVAILABLE\",\"message\":\"busy\"}", 0)))
                .isInstanceOf(BillerPayResult.NotProcessed.class);
    }

    @Test
    void anAmbiguousServerErrorIsUnknownNeverAFailure() {
        assertThat(pay(answering(500, "oops", 0))).isEqualTo(new BillerPayResult.Unknown("ERROR"));
    }

    @Test
    void aRefusedConnectionIsKnownNotProcessed() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();   // free the port: nothing listens there now
        }
        ElectricityAdapter adapter = new ElectricityAdapter(new BillerConnectionProperties.Connection(
                "http://127.0.0.1:" + closedPort + "/electricity", "k", Duration.ofSeconds(1)));

        assertThat(pay(adapter)).isEqualTo(new BillerPayResult.NotProcessed("NOT_PROCESSED"));
    }

    @Test
    void aTimeoutIsUnknown() {
        assertThat(pay(answering(200, "{\"status\":\"ACCEPTED\",\"receiptNo\":\"ER-1\"}", 2_000)))
                .isEqualTo(new BillerPayResult.Unknown("TIMEOUT"));
    }

    @Test
    void statusFindsTheAcceptedPaymentOrNothing() {
        ElectricityAdapter adapter = answering(200, """
                {"reference":"pay-1","amount":1845.00,"receiptNo":"ER-100001","status":"ACCEPTED"}""", 0);
        assertThat(adapter.status("pay-1")).isEqualTo(new BillerStatusResult.Accepted(new BigDecimal("1845.00"), "ER-100001"));

        server.stop(0);
        assertThat(answering(404, "{\"errorCode\":\"PAYMENT_NOT_FOUND\"}", 0).status("pay-2"))
                .isInstanceOf(BillerStatusResult.NotFound.class);
    }

    private BillerPayResult pay(ElectricityAdapter adapter) {
        return executor.call("MOCK_ELECTRICITY", () -> adapter.pay("1000000001", new BigDecimal("1845.00"), "pay-1"),
                DefaultBillerService::payFailure);
    }

    private ElectricityAdapter answering(int status, String body, long delayMillis) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/electricity/payments", exchange -> {
            seenBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return new ElectricityAdapter(new BillerConnectionProperties.Connection(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/electricity", "k", Duration.ofSeconds(5)));
    }
}
