package com.billpay.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.billpay.TestcontainersConfiguration;
import com.billpay.gateway.GatewayClient;
import com.billpay.shared.Ids;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Refunds with the gateway scripted: settled by webhook, failing into manual review, and the four-eyes rule. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class RefundTests {

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    GatewayClient gateway;

    @Test
    void aRefundTheGatewayAcceptsLaterIsSettledByTheWebhook() {
        when(gateway.refund(anyString(), any(), anyString())).thenReturn(new GatewayClient.GatewayRefund("rfnd_slow_1", false));
        when(gateway.verifyWebhook(any(), any())).thenReturn(true);
        UUID payment = paidPaymentGoingToRefund();

        await().atMost(Duration.ofSeconds(10)).until(() -> "CREATED".equals(refundStatus(payment)));
        assertThat(state(payment)).isEqualTo("REFUND_PENDING");

        String event = """
                {"event":"refund.processed","payload":{"refund":{"entity":{"id":"rfnd_slow_1","status":"processed"}},
                 "payment":{"entity":{"id":"pay_x","order_id":"order_%s"}}}}""".formatted(payment);
        client.post().uri("/api/v1/webhooks/gateway/razorpay")
                .header("X-Razorpay-Signature", "checked-by-mock").header("X-Razorpay-Event-Id", "evt_" + payment)
                .contentType(MediaType.APPLICATION_JSON).body(event.getBytes(StandardCharsets.UTF_8))
                .exchange().expectStatus().isOk();

        await().atMost(Duration.ofSeconds(10)).until(() -> "REFUNDED".equals(state(payment)));
        assertThat(refundStatus(payment)).isEqualTo("PROCESSED");
    }

    @Test
    void aRefundThatKeepsFailingGoesToAnOperator() {
        when(gateway.refund(anyString(), any(), anyString()))
                .thenThrow(new GatewayClient.GatewayUnavailableException("gateway down", null));
        UUID payment = paidPaymentGoingToRefund();
        await().atMost(Duration.ofSeconds(10)).until(() -> jobAttempts(payment) >= 1);

        // Jump to the last attempt.
        jdbc.sql("UPDATE scheduler.job SET attempts = 5, run_at = now() WHERE dedupe_key = :k AND status = 'PENDING'")
                .param("k", "refund-create:" + payment + ":1").update();

        await().atMost(Duration.ofSeconds(10)).until(() -> "MANUAL_REVIEW".equals(state(payment)));
        assertThat(refundStatus(payment)).isEqualTo("FAILED");
    }

    @Test
    void theSecondApproverMustBeADifferentPerson() {
        UUID refund = Ids.newId();
        UUID payment = insertPayment("FAILED");
        jdbc.sql("""
                INSERT INTO payments.refund (id, payment_id, amount, status, reason, requested_by, idempotency_key)
                VALUES (:id, :p, 6000, 'AWAITING_APPROVAL', 'operator refund', 'operator-1', :id)
                """).param("id", refund).param("p", payment).update();

        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO payments.refund_approval (id, refund_id, approver_id, decision)
                VALUES (:id, :r, 'operator-1', 'APPROVED')
                """).param("id", Ids.newId()).param("r", refund).update())
                .hasMessageContaining("different person");
    }

    /** A payment the gateway captured, then moved to REFUND_PENDING, as the biller job would. */
    private UUID paidPaymentGoingToRefund() {
        UUID payment = insertPayment("GATEWAY_PAID");
        jdbc.sql("""
                INSERT INTO payments.gateway_order (id, payment_id, razorpay_order_id, amount_paise, status, razorpay_payment_id)
                VALUES (:id, :p, :o, 186345, 'PAID', 'pay_x')
                """).param("id", Ids.newId()).param("p", payment).param("o", "order_" + payment).update();
        machine().move(payment, PaymentState.GATEWAY_PAID, PaymentState.REFUND_PENDING, "Biller refused", "BILLER");
        return payment;
    }

    @Autowired
    org.springframework.context.ApplicationContext context;

    private com.billpay.payments.internal.TestAccess.Machine machine() {
        return com.billpay.payments.internal.TestAccess.machine(context);
    }

    private UUID insertPayment(String state) {
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO payments.payment (id, user_id, bill_id, biller_id, amount, fee, state, idempotency_key,
                                              request_hash, state_entered_at)
                VALUES (:id, :u, :b, :biller, 1845.00, 18.45, :state, :key, 'h', now())
                """).param("id", id).param("u", UUID.randomUUID()).param("b", UUID.randomUUID())
                .param("biller", PaymentTestSupport.BILLER).param("state", state).param("key", "k-" + id).update();
        return id;
    }

    private String state(UUID payment) {
        return jdbc.sql("SELECT state FROM payments.payment WHERE id = :id").param("id", payment).query(String.class).single();
    }

    private String refundStatus(UUID payment) {
        return jdbc.sql("SELECT status FROM payments.refund WHERE payment_id = :id").param("id", payment)
                .query(String.class).optional().orElse(null);
    }

    private int jobAttempts(UUID payment) {
        return jdbc.sql("SELECT attempts FROM scheduler.job WHERE dedupe_key = :k").param("k", "refund-create:" + payment + ":1")
                .query(Integer.class).optional().orElse(0);
    }
}
