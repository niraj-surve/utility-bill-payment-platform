package com.billpay.payments;

import static com.billpay.payments.PaymentTestSupport.BILLER;
import static com.billpay.payments.PaymentTestSupport.customerWithBill;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.billpay.TestcontainersConfiguration;
import com.billpay.billers.BillerService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/** POST /payments, idempotency, and the webhook moving the payment (with the simulated gateway). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class StartPaymentTests {

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    BillerService billers;

    @BeforeEach
    void billerUp() {
        when(billers.isAvailable(any())).thenReturn(true);
    }

    @Test
    void startsAPaymentWithTheFeeAndACheckoutOrder() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");

        start(c, "key-" + UUID.randomUUID(), "1845.00").expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.state").isEqualTo("INITIATED")
                .jsonPath("$.display_status").isEqualTo("Waiting for your payment")
                .jsonPath("$.amount").isEqualTo("1845.00")
                .jsonPath("$.fee").isEqualTo("18.45")
                .jsonPath("$.total").isEqualTo("1863.45")
                .jsonPath("$.checkout.key_id").isEqualTo("sim_test_key")
                .jsonPath("$.checkout.order_id").value(String.class, id -> assertThat(id).startsWith("order_sim_"))
                .jsonPath("$.checkout.amount_paise").isEqualTo(186345)
                .jsonPath("$.timeline[0].state").isEqualTo("INITIATED");
    }

    @Test
    void theSameKeyAndBodyReturnTheOriginalPayment() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        String key = "key-" + UUID.randomUUID();
        String first = idOf(start(c, key, "1845.00").expectStatus().isCreated());

        String second = idOf(start(c, key, "1845.00").expectStatus().isOk()
                .expectHeader().valueEquals("Idempotent-Replayed", "true"));

        assertThat(second).isEqualTo(first);
        assertThat(count(c.billId())).isEqualTo(1);
    }

    @Test
    void theSameKeyWithADifferentBodyIsRefused() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        String key = "key-" + UUID.randomUUID();
        start(c, key, "1845.00").expectStatus().isCreated();

        start(c, key, "1845.50").expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void anIdempotencyKeyIsRequired() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");

        client.post().uri("/api/v1/payments").header("Authorization", "Bearer " + c.token())
                .body(Map.of("bill_id", c.billId(), "amount", "1845.00"))
                .exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.code").isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
    }

    @Test
    void partialPaymentsAreRefused() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");

        start(c, "key-" + UUID.randomUUID(), "1000.00").expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.code").isEqualTo("AMOUNT_NOT_BILL_AMOUNT");
    }

    @Test
    void moreThanTwoDecimalsIsRejectedNotRounded() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");

        start(c, "key-" + UUID.randomUUID(), "1845.001").expectStatus().isBadRequest()
                .expectBody().jsonPath("$.errors[0].field").isEqualTo("amount");
    }

    @Test
    void noPaymentIsCreatedWhenTheBillerIsDown() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        when(billers.isAvailable(BILLER)).thenReturn(false);

        start(c, "key-" + UUID.randomUUID(), "1845.00").expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo("BILLER_UNAVAILABLE");
        assertThat(count(c.billId())).isZero();
    }

    @Test
    void aBillCannotHaveTwoPaymentsInProgress() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        start(c, "key-" + UUID.randomUUID(), "1845.00").expectStatus().isCreated();

        start(c, "key-" + UUID.randomUUID(), "1845.00").expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("BILL_ALREADY_PAID");
    }

    @Test
    void theSignedWebhookMarksThePaymentPaidAtTheGateway() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        String id = idOf(start(c, "key-" + UUID.randomUUID(), "1845.00").expectStatus().isCreated());

        simulatePay(c, id, "success");

        await().atMost(Duration.ofSeconds(5)).until(() -> stateOf(id).equals("GATEWAY_PAID")
                || stateOf(id).equals("BILLER_CONFIRMED") || stateOf(id).equals("COMPLETED")
                || stateOf(id).equals("BILLER_UNKNOWN") || stateOf(id).equals("REFUND_PENDING"));
        assertThat(jdbc.sql("SELECT status FROM payments.gateway_order WHERE payment_id = CAST(:id AS uuid)")
                .param("id", id).query(String.class).single()).isEqualTo("PAID");
    }

    @Test
    void aFailedCheckoutFailsThePayment() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        String id = idOf(start(c, "key-" + UUID.randomUUID(), "1845.00").expectStatus().isCreated());

        simulatePay(c, id, "failure");

        await().atMost(Duration.ofSeconds(5)).until(() -> stateOf(id).equals("FAILED"));
        client.get().uri("/api/v1/payments/" + id).header("Authorization", "Bearer " + c.token()).exchange()
                .expectBody().jsonPath("$.display_status").isEqualTo("Payment did not go through");
    }

    @Test
    void aWebhookWithABadSignatureIsRefusedAndNotStored() {
        long before = jdbc.sql("SELECT count(*) FROM payments.gateway_event").query(Long.class).single();

        client.post().uri("/api/v1/webhooks/gateway/razorpay")
                .header("X-Razorpay-Signature", "0".repeat(64))
                .header("X-Razorpay-Event-Id", "evt_forged")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"event\":\"order.paid\"}".getBytes(StandardCharsets.UTF_8))
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo("INVALID_WEBHOOK_SIGNATURE");

        assertThat(jdbc.sql("SELECT count(*) FROM payments.gateway_event").query(Long.class).single()).isEqualTo(before);
    }

    private RestTestClient.ResponseSpec start(PaymentTestSupport.Customer c, String key, String amount) {
        return client.post().uri("/api/v1/payments")
                .header("Authorization", "Bearer " + c.token())
                .header("Idempotency-Key", key)
                .body(Map.of("bill_id", c.billId(), "amount", amount))
                .exchange();
    }

    private void simulatePay(PaymentTestSupport.Customer c, String paymentId, String outcome) {
        String orderId = jdbc.sql("SELECT razorpay_order_id FROM payments.gateway_order WHERE payment_id = CAST(:id AS uuid)")
                .param("id", paymentId).query(String.class).single();
        client.post().uri("/api/v1/dev/gateway/orders/" + orderId + "/pay?outcome=" + outcome)
                .header("Authorization", "Bearer " + c.token())
                .exchange()
                .expectStatus().isAccepted();
    }

    private String stateOf(String paymentId) {
        return jdbc.sql("SELECT state FROM payments.payment WHERE id = CAST(:id AS uuid)")
                .param("id", paymentId).query(String.class).single();
    }

    private long count(UUID billId) {
        return jdbc.sql("SELECT count(*) FROM payments.payment WHERE bill_id = :id").param("id", billId).query(Long.class).single();
    }

    private static String idOf(RestTestClient.ResponseSpec response) {
        record Id(String id) {
        }
        return response.returnResult(Id.class).getResponseBody().id();
    }
}
