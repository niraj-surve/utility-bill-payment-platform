package com.billpay.payments;

import static com.billpay.payments.PaymentTestSupport.BILLER;
import static com.billpay.payments.PaymentTestSupport.customerWithBill;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.billpay.TestcontainersConfiguration;
import com.billpay.billers.BillerPayResult;
import com.billpay.billers.BillerService;
import com.billpay.billers.BillerStatusResult;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * The whole money flow with the biller's answers scripted: webhook, biller job, status checks,
 * receipt, bill marked paid. Everything except the biller is real (database, jobs, state machine).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class PaymentLifecycleTests {

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    BillerService billers;

    @Autowired
    com.billpay.ledger.Ledger ledger;

    @BeforeEach
    void billerUp() {
        when(billers.isAvailable(any())).thenReturn(true);
    }

    @Test
    void happyPathEndsCompletedWithAReceiptAndThePaidBill() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        when(billers.pay(eq(BILLER), eq(c.consumerNumber()), eq(new BigDecimal("1845.00")), any()))
                .thenReturn(new BillerPayResult.Accepted("ER-777"));

        String id = payAndConfirmAtGateway(c);

        await().atMost(Duration.ofSeconds(10)).until(() -> "COMPLETED".equals(stateOf(id)));
        client.get().uri("/api/v1/payments/" + id).header("Authorization", "Bearer " + c.token()).exchange()
                .expectBody()
                .jsonPath("$.display_status").isEqualTo("Paid")
                .jsonPath("$.receipt_number").value(String.class, n -> assertThat(n).startsWith("BP-"))
                .jsonPath("$.receipt_url").isEqualTo("/api/v1/payments/" + id + "/receipt")
                .jsonPath("$.timeline[*].state").isEqualTo(java.util.List.of(
                        "INITIATED", "GATEWAY_PAID", "BILLER_CONFIRMED", "COMPLETED"));
        assertThat(jdbc.sql("SELECT status FROM billing.bill WHERE id = :id").param("id", c.billId())
                .query(String.class).single()).isEqualTo("PAID");
        assertThat(jdbc.sql("SELECT biller_receipt FROM payments.receipt WHERE payment_id = CAST(:id AS uuid)")
                .param("id", id).query(String.class).single()).isEqualTo("ER-777");

        // The books: captured, then split between the biller and the fee; nothing left in user funds.
        var entries = ledger.entriesFor(UUID.fromString(id));
        assertThat(entries).extracting(e -> e.kind() + " " + e.side() + " " + e.account() + " " + e.amount().toPlainString())
                .containsExactly(
                        "CAPTURE DEBIT GATEWAY_CLEARING 1863.45", "CAPTURE CREDIT USER_FUNDS 1863.45",
                        "BILLER_PAY DEBIT USER_FUNDS 1845.00", "BILLER_PAY CREDIT BILLER_PAYABLE 1845.00",
                        "FEE DEBIT USER_FUNDS 18.45", "FEE CREDIT PLATFORM_FEE 18.45");

        // The receipt: JSON by default, and a real PDF on request.
        when(billers.name(BILLER)).thenReturn("Mock Electricity Board");
        client.get().uri("/api/v1/payments/" + id + "/receipt").header("Authorization", "Bearer " + c.token()).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.total").isEqualTo("1863.45")
                .jsonPath("$.biller_receipt").isEqualTo("ER-777")
                .jsonPath("$.biller_name").isEqualTo("Mock Electricity Board")
                .jsonPath("$.consumer_number_masked").isEqualTo("••••" + c.consumerNumber().substring(6));
        byte[] pdf = client.get().uri("/api/v1/payments/" + id + "/receipt")
                .header("Authorization", "Bearer " + c.token()).header("Accept", "application/pdf").exchange()
                .expectStatus().isOk()
                .expectHeader().contentType("application/pdf")
                .expectBody(byte[].class).returnResult().getResponseBody();
        String text = new String(pdf, java.nio.charset.StandardCharsets.ISO_8859_1);
        assertThat(text).startsWith("%PDF-1.4").endsWith("%%EOF\n").contains("Rs. 1863.45").contains("ER-777")
                .doesNotContain(c.consumerNumber());   // the full consumer number never appears
    }

    @Test
    void theReceiptIsNotReadyBeforeThePaymentCompletes() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        String id = client.post().uri("/api/v1/payments")
                .header("Authorization", "Bearer " + c.token()).header("Idempotency-Key", "key-" + UUID.randomUUID())
                .body(Map.of("bill_id", c.billId(), "amount", "1845.00"))
                .exchange().expectStatus().isCreated()
                .returnResult(Map.class).getResponseBody().get("id").toString();

        client.get().uri("/api/v1/payments/" + id + "/receipt").header("Authorization", "Bearer " + c.token()).exchange()
                .expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("RECEIPT_NOT_READY");
    }

    @Test
    void aBillerRefusalIsRefundedInFull() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        when(billers.pay(any(), eq(c.consumerNumber()), any(), any())).thenReturn(new BillerPayResult.Rejected("BILL_ALREADY_PAID"));

        String id = payAndConfirmAtGateway(c);

        await().atMost(Duration.ofSeconds(10)).until(() -> "REFUNDED".equals(stateOf(id)));
        // Captured, refund started, refund settled: the customer has all 1,863.45 back.
        assertThat(ledger.entriesFor(UUID.fromString(id))).extracting(e -> e.kind().name())
                .containsExactly("CAPTURE", "CAPTURE", "REFUND", "REFUND", "REFUND_SETTLED", "REFUND_SETTLED");
        assertThat(jdbc.sql("SELECT status || ' ' || amount FROM payments.refund WHERE payment_id = CAST(:id AS uuid)")
                .param("id", id).query(String.class).single()).isEqualTo("PROCESSED 1863.45");
        client.get().uri("/api/v1/payments/" + id).header("Authorization", "Bearer " + c.token()).exchange()
                .expectBody().jsonPath("$.display_status").isEqualTo("Refunded");
    }

    @Test
    void aTimeoutIsNeverAFailureTheStatusCheckFindsThePayment() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        when(billers.pay(any(), eq(c.consumerNumber()), any(), any())).thenReturn(new BillerPayResult.Unknown("TIMEOUT"));

        String id = payAndConfirmAtGateway(c);
        await().atMost(Duration.ofSeconds(10)).until(() -> "BILLER_UNKNOWN".equals(stateOf(id)));
        client.get().uri("/api/v1/payments/" + id).header("Authorization", "Bearer " + c.token()).exchange()
                .expectBody().jsonPath("$.display_status").isEqualTo("We are confirming this with your biller");

        when(billers.status(BILLER, id)).thenReturn(new BillerStatusResult.Accepted(new BigDecimal("1845.00"), "ER-888"));
        runStatusCheckNow(id);

        await().atMost(Duration.ofSeconds(10)).until(() -> "COMPLETED".equals(stateOf(id)));
    }

    @Test
    void aDifferentAmountAtTheBillerGoesToManualReview() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        when(billers.pay(any(), eq(c.consumerNumber()), any(), any())).thenReturn(new BillerPayResult.Unknown("ERROR"));

        String id = payAndConfirmAtGateway(c);
        await().atMost(Duration.ofSeconds(10)).until(() -> "BILLER_UNKNOWN".equals(stateOf(id)));
        when(billers.status(BILLER, id)).thenReturn(new BillerStatusResult.Accepted(new BigDecimal("1800.00"), "ER-9"));
        runStatusCheckNow(id);

        await().atMost(Duration.ofSeconds(10)).until(() -> "MANUAL_REVIEW".equals(stateOf(id)));
    }

    @Test
    void notProcessedIsRetriedAndRefundedWhenTheBudgetRunsOut() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        when(billers.pay(any(), eq(c.consumerNumber()), any(), any())).thenReturn(new BillerPayResult.NotProcessed("NOT_PROCESSED"));

        String id = payAndConfirmAtGateway(c);
        // The first attempt failed: a retry is scheduled about a minute later, the payment waits.
        await().atMost(Duration.ofSeconds(10)).until(() -> jobAttempts("biller-pay:" + id) == 1 && "PENDING".equals(jobStatus("biller-pay:" + id)));
        assertThat(stateOf(id)).isEqualTo("GATEWAY_PAID");

        // Jump to the last attempt: still not processed, so the customer gets a refund.
        jdbc.sql("UPDATE scheduler.job SET attempts = 5, run_at = now() WHERE dedupe_key = :k").param("k", "biller-pay:" + id).update();

        await().atMost(Duration.ofSeconds(10)).until(() -> "REFUNDED".equals(stateOf(id)));
    }

    private String payAndConfirmAtGateway(PaymentTestSupport.Customer c) {
        record Started(String id, Map<String, Object> checkout) {
        }
        Started started = client.post().uri("/api/v1/payments")
                .header("Authorization", "Bearer " + c.token())
                .header("Idempotency-Key", "key-" + UUID.randomUUID())
                .body(Map.of("bill_id", c.billId(), "amount", "1845.00"))
                .exchange().expectStatus().isCreated()
                .returnResult(Started.class).getResponseBody();
        client.post().uri("/api/v1/dev/gateway/orders/" + started.checkout().get("order_id") + "/pay")
                .header("Authorization", "Bearer " + c.token())
                .exchange().expectStatus().isAccepted();
        return started.id();
    }

    private void runStatusCheckNow(String paymentId) {
        await().atMost(Duration.ofSeconds(5)).until(() -> jobStatus("biller-status:" + paymentId) != null);
        jdbc.sql("UPDATE scheduler.job SET run_at = now() WHERE dedupe_key = :k").param("k", "biller-status:" + paymentId).update();
    }

    private String stateOf(String paymentId) {
        return jdbc.sql("SELECT state FROM payments.payment WHERE id = CAST(:id AS uuid)").param("id", paymentId).query(String.class).single();
    }

    private String jobStatus(String key) {
        return jdbc.sql("SELECT status FROM scheduler.job WHERE dedupe_key = :k").param("k", key).query(String.class).optional().orElse(null);
    }

    private int jobAttempts(String key) {
        return jdbc.sql("SELECT attempts FROM scheduler.job WHERE dedupe_key = :k").param("k", key).query(Integer.class).optional().orElse(0);
    }
}
