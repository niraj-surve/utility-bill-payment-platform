package com.billpay.ops;

import static com.billpay.payments.PaymentTestSupport.BILLER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.billpay.TestUsers;
import com.billpay.TestcontainersConfiguration;
import com.billpay.billers.BillerService;
import com.billpay.payments.PaymentTestSupport;
import com.billpay.shared.Ids;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/** The back office: search, detail, four-eyes refunds, supervisor resolution, audit, roles. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class OpsPaymentTests {

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PasswordEncoder encoder;

    @MockitoBean
    BillerService billers;

    String operator;
    String secondOperator;
    String supervisor;

    @BeforeEach
    void staff() {
        when(billers.name(any())).thenReturn("Mock Electricity Board");
        when(billers.isAvailable(any())).thenReturn(true);
        operator = TestUsers.tokenForRole(client, jdbc, encoder, "OPERATOR");
        secondOperator = TestUsers.tokenForRole(client, jdbc, encoder, "OPERATOR");
        supervisor = TestUsers.tokenForRole(client, jdbc, encoder, "SUPERVISOR");
    }

    @Test
    void customersCannotUseTheBackOffice() {
        client.get().uri("/api/v1/ops/payments").header("Authorization", "Bearer " + TestUsers.customerToken(client))
                .exchange().expectStatus().isForbidden();
    }

    @Test
    void operatorsFindAPaymentByTheCustomersEmailAndSeeEverything() {
        PaymentTestSupport.Customer c = PaymentTestSupport.customerWithBill(client, jdbc, billers, "1845.00");
        UUID payment = insertPayment(c.billId(), "1845.00", "GATEWAY_PAID");
        String email = emailOf(c);

        client.get().uri("/api/v1/ops/payments?user_email=" + email).header("Authorization", "Bearer " + operator).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items[0].id").isEqualTo(payment.toString())
                .jsonPath("$.items[0].user_email").isEqualTo(email)
                .jsonPath("$.items[0].biller_name").isEqualTo("Mock Electricity Board");

        client.get().uri("/api/v1/ops/payments/" + payment).header("Authorization", "Bearer " + operator).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.payment.state").isEqualTo("GATEWAY_PAID")
                .jsonPath("$.razorpay_payment_id").isEqualTo("pay_" + payment.toString().substring(0, 8));
    }

    @Test
    void aSmallRefundStartsAtOnce() {
        PaymentTestSupport.Customer c = PaymentTestSupport.customerWithBill(client, jdbc, billers, "1845.00");
        UUID payment = insertPayment(c.billId(), "1845.00", "GATEWAY_PAID");

        refund(operator, payment).expectStatus().isAccepted().expectBody().jsonPath("$.awaiting_approval").isEqualTo(false);

        await().atMost(Duration.ofSeconds(10)).until(() -> "REFUNDED".equals(state(payment)));
        assertThat(audited("REFUND_REQUESTED", payment)).isEqualTo(1);
    }

    @Test
    void aLargeRefundNeedsADifferentSecondOperator() {
        PaymentTestSupport.Customer c = PaymentTestSupport.customerWithBill(client, jdbc, billers, "6000.00");
        UUID payment = insertPayment(c.billId(), "6000.00", "GATEWAY_PAID");

        refund(operator, payment).expectStatus().isAccepted().expectBody().jsonPath("$.awaiting_approval").isEqualTo(true);
        String refundId = refundIdOf(payment);
        assertThat(state(payment)).isEqualTo("GATEWAY_PAID");   // nothing moves without the second person

        refund(operator, payment).expectStatus().isEqualTo(409).expectBody().jsonPath("$.code").isEqualTo("SECOND_APPROVER_REQUIRED");
        approve(operator, refundId).expectStatus().isForbidden().expectBody().jsonPath("$.code").isEqualTo("SAME_APPROVER");

        approve(secondOperator, refundId).expectStatus().isNoContent();

        await().atMost(Duration.ofSeconds(10)).until(() -> "REFUNDED".equals(state(payment)));
    }

    @Test
    void noManualRefundWhileTheBillerMayHoldTheMoney() {
        PaymentTestSupport.Customer c = PaymentTestSupport.customerWithBill(client, jdbc, billers, "1845.00");
        UUID payment = insertPayment(c.billId(), "1845.00", "BILLER_UNKNOWN");

        refund(operator, payment).expectStatus().isEqualTo(409).expectBody().jsonPath("$.code").isEqualTo("PAYMENT_NOT_REFUNDABLE");
    }

    @Test
    void onlyASupervisorResolvesManualReviewAndItIsAudited() {
        PaymentTestSupport.Customer c = PaymentTestSupport.customerWithBill(client, jdbc, billers, "1845.00");
        UUID payment = insertPayment(c.billId(), "1845.00", "MANUAL_REVIEW");

        resolve(operator, payment).expectStatus().isForbidden();
        resolve(supervisor, payment).expectStatus().isNoContent();

        assertThat(state(payment)).isEqualTo("COMPLETED");
        assertThat(audited("PAYMENT_RESOLVED", payment)).isEqualTo(1);

        client.get().uri("/api/v1/ops/audit?entity_type=PAYMENT&entity_id=" + payment).header("Authorization", "Bearer " + supervisor)
                .exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.items.length()").value(Integer.class, n -> assertThat(n).isGreaterThanOrEqualTo(3));
        client.get().uri("/api/v1/ops/audit").header("Authorization", "Bearer " + operator).exchange().expectStatus().isForbidden();
    }

    @Test
    void theDashboardCountsPaymentsByState() {
        client.get().uri("/api/v1/ops/metrics/summary").header("Authorization", "Bearer " + operator).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.payments_by_state.COMPLETED").exists().jsonPath("$.success_rate_last24h").exists();
    }

    private RestTestClient.ResponseSpec refund(String token, UUID payment) {
        return client.post().uri("/api/v1/ops/payments/" + payment + "/refunds").header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", "refund-" + UUID.randomUUID()).body(Map.of("reason", "Customer asked")).exchange();
    }

    private RestTestClient.ResponseSpec approve(String token, String refundId) {
        return client.post().uri("/api/v1/ops/refunds/" + refundId + "/approval").header("Authorization", "Bearer " + token)
                .body(Map.of("decision", "APPROVED", "note", "checked")).exchange();
    }

    private RestTestClient.ResponseSpec resolve(String token, UUID payment) {
        return client.post().uri("/api/v1/ops/payments/" + payment + "/resolve").header("Authorization", "Bearer " + token)
                .body(Map.of("outcome", "COMPLETE", "note", "Biller confirmed by phone")).exchange();
    }

    private UUID insertPayment(UUID billId, String amount, String state) {
        UUID id = Ids.newId();
        BigDecimal value = new BigDecimal(amount);
        UUID user = jdbc.sql("SELECT a.user_id FROM billing.bill b JOIN billing.biller_account a ON a.id = b.biller_account_id WHERE b.id = :b")
                .param("b", billId).query(UUID.class).single();
        jdbc.sql("""
                INSERT INTO payments.payment (id, user_id, bill_id, biller_id, amount, fee, state, idempotency_key, request_hash, state_entered_at)
                VALUES (:id, :u, :b, :biller, :amount, :fee, :state, :key, 'h', now())
                """).param("id", id).param("u", user).param("b", billId).param("biller", BILLER).param("amount", value)
                .param("fee", value.movePointLeft(2).setScale(2, java.math.RoundingMode.HALF_UP)).param("state", state).param("key", "k-" + id).update();
        jdbc.sql("""
                INSERT INTO payments.gateway_order (id, payment_id, razorpay_order_id, amount_paise, status, razorpay_payment_id)
                VALUES (:gid, :id, :o, 100, 'PAID', :rp)
                """).param("gid", Ids.newId()).param("id", id).param("o", "order_" + id).param("rp", "pay_" + id.toString().substring(0, 8)).update();
        if (!state.equals("INITIATED")) {
            // A captured payment has its capture posted; insert it so later postings balance the books.
            jdbc.sql("""
                    WITH tx AS (INSERT INTO ledger.ledger_transaction (id, payment_id, kind, memo) VALUES (:tx, :id, 'CAPTURE', 'test') RETURNING id)
                    INSERT INTO ledger.ledger_entry (transaction_id, account_id, amount, side)
                    SELECT tx.id, a.id, :total, CASE a.code WHEN 'GATEWAY_CLEARING' THEN 'DEBIT' ELSE 'CREDIT' END
                    FROM tx, ledger.ledger_account a WHERE a.code IN ('GATEWAY_CLEARING', 'USER_FUNDS')
                    """).param("tx", Ids.newId()).param("id", id)
                    .param("total", value.add(value.movePointLeft(2).setScale(2, java.math.RoundingMode.HALF_UP))).update();
        }
        return id;
    }

    private String refundIdOf(UUID payment) {
        return jdbc.sql("SELECT id::text FROM payments.refund WHERE payment_id = :p").param("p", payment).query(String.class).single();
    }

    private String state(UUID payment) {
        return jdbc.sql("SELECT state FROM payments.payment WHERE id = :id").param("id", payment).query(String.class).single();
    }

    private long audited(String action, UUID payment) {
        return jdbc.sql("SELECT count(*) FROM audit.audit_event WHERE action = :a AND entity_id = :id")
                .param("a", action).param("id", payment.toString()).query(Long.class).single();
    }

    private String emailOf(PaymentTestSupport.Customer c) {
        return jdbc.sql("""
                SELECT u.email FROM identity.app_user u JOIN billing.biller_account a ON a.user_id = u.id
                JOIN billing.bill b ON b.biller_account_id = a.id WHERE b.id = :b
                """).param("b", c.billId()).query(String.class).single();
    }
}
