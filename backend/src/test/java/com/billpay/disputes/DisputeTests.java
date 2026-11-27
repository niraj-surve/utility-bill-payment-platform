package com.billpay.disputes;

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

/** FR-OP-9 and NFR-11: disputes, who can see what, and billers isolated from each other. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class DisputeTests {

    static final UUID WATER = UUID.fromString("019ac400-0000-7000-8000-000000000002");

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PasswordEncoder encoder;

    @MockitoBean
    BillerService billers;

    PaymentTestSupport.Customer customer;
    UUID payment;
    String operator;

    @BeforeEach
    void paidPayment() {
        when(billers.name(any())).thenReturn("Mock Electricity Board");
        customer = PaymentTestSupport.customerWithBill(client, jdbc, billers, "1845.00");
        payment = Ids.newId();
        UUID user = jdbc.sql("SELECT a.user_id FROM billing.bill b JOIN billing.biller_account a ON a.id = b.biller_account_id WHERE b.id = :b")
                .param("b", customer.billId()).query(UUID.class).single();
        jdbc.sql("""
                INSERT INTO payments.payment (id, user_id, bill_id, biller_id, amount, fee, state, idempotency_key, request_hash, state_entered_at)
                VALUES (:id, :u, :b, :biller, 1845.00, 18.45, 'COMPLETED', :key, 'h', now())
                """).param("id", payment).param("u", user).param("b", customer.billId()).param("biller", BILLER).param("key", "k-" + payment).update();
        operator = TestUsers.tokenForRole(client, jdbc, encoder, "OPERATOR");
    }

    @Test
    void aCustomerRaisesOneOpenDisputePerPayment() {
        String key = "dispute-" + UUID.randomUUID();
        raise(customer.token(), key).expectStatus().isCreated().expectBody().jsonPath("$.status").isEqualTo("OPEN");
        String id = disputeId();

        // Same key again: the same dispute, not a second one.
        raise(customer.token(), key).expectStatus().isCreated().expectBody().jsonPath("$.id").isEqualTo(id);
        raise(customer.token(), "dispute-" + UUID.randomUUID()).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("DISPUTE_ALREADY_OPEN");
    }

    @Test
    void anotherCustomerSeesNothing() {
        raise(customer.token(), "dispute-" + UUID.randomUUID()).expectStatus().isCreated();
        String stranger = TestUsers.customerToken(client);

        client.get().uri("/api/v1/disputes/" + disputeId()).header("Authorization", "Bearer " + stranger).exchange().expectStatus().isNotFound();
        raise(stranger, "dispute-" + UUID.randomUUID()).expectStatus().isNotFound();
    }

    @Test
    void staffRepliesSharedOrInternalAndTheCustomerIsTold() {
        raise(customer.token(), "dispute-" + UUID.randomUUID()).expectStatus().isCreated();
        String id = disputeId();

        opsComment(id, "We are checking with the biller.", "CUSTOMER").expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("INVESTIGATING");
        opsComment(id, "Biller support ticket 42.", "INTERNAL").expectStatus().isOk();

        client.get().uri("/api/v1/disputes/" + id).header("Authorization", "Bearer " + customer.token()).exchange()
                .expectBody()
                .jsonPath("$.comments.length()").isEqualTo(1)
                .jsonPath("$.comments[0].body").isEqualTo("We are checking with the biller.");
        await().atMost(Duration.ofSeconds(15)).until(() -> jdbc.sql(
                "SELECT count(*) FROM notifications.notification WHERE template = 'DISPUTE_REPLY' AND link = :l AND channel = 'IN_APP'")
                .param("l", "/disputes/" + id).query(Long.class).single() == 1);
    }

    @Test
    void aBillerUserSeesOnlyDisputesForTheirOwnBiller() {
        raise(customer.token(), "dispute-" + UUID.randomUUID()).expectStatus().isCreated();
        String id = disputeId();

        client.get().uri("/api/v1/biller/disputes/" + id).header("Authorization", "Bearer " + billerUser(BILLER)).exchange()
                .expectStatus().isOk();
        client.get().uri("/api/v1/biller/disputes/" + id).header("Authorization", "Bearer " + billerUser(WATER)).exchange()
                .expectStatus().isNotFound();
        client.get().uri("/api/v1/biller/disputes").header("Authorization", "Bearer " + billerUser(WATER)).exchange()
                .expectBody().jsonPath("$.items[?(@.id == '" + id + "')]").isEmpty();
    }

    @Test
    void aResolutionNeedsAReasonAndIsAudited() {
        raise(customer.token(), "dispute-" + UUID.randomUUID()).expectStatus().isCreated();
        String id = disputeId();

        resolve(id, Map.of("status", "RESOLVED", "resolution", "")).expectStatus().isBadRequest();
        resolve(id, Map.of("status", "RESOLVED", "resolution", "Biller confirmed the payment on 21 Nov")).expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("RESOLVED");

        assertThat(jdbc.sql("SELECT count(*) FROM audit.audit_event WHERE action = 'DISPUTE_RESOLVED' AND entity_id = :id")
                .param("id", id).query(Long.class).single()).isEqualTo(1);
    }

    private RestTestClient.ResponseSpec raise(String token, String key) {
        return client.post().uri("/api/v1/disputes").header("Authorization", "Bearer " + token).header("Idempotency-Key", key)
                .body(Map.of("payment_id", payment, "reason", "Bill still shows unpaid", "description", "The biller says I have not paid."))
                .exchange();
    }

    private RestTestClient.ResponseSpec opsComment(String id, String body, String visibility) {
        return client.post().uri("/api/v1/ops/disputes/" + id + "/comments").header("Authorization", "Bearer " + operator)
                .body(Map.of("body", body, "visibility", visibility)).exchange();
    }

    private RestTestClient.ResponseSpec resolve(String id, Map<String, String> body) {
        return client.post().uri("/api/v1/ops/disputes/" + id + "/resolution").header("Authorization", "Bearer " + operator)
                .body(body).exchange();
    }

    private String disputeId() {
        return jdbc.sql("SELECT id::text FROM disputes.dispute WHERE payment_id = :p ORDER BY created_at DESC LIMIT 1")
                .param("p", payment).query(String.class).single();
    }

    private String billerUser(UUID billerId) {
        String email = TestUsers.uniqueEmail();
        UUID id = Ids.newId();
        jdbc.sql("INSERT INTO identity.app_user (id, email, password_hash, role) VALUES (:id, :e, :h, 'BILLER_USER')")
                .param("id", id).param("e", email).param("h", encoder.encode(TestUsers.PASSWORD)).update();
        jdbc.sql("INSERT INTO identity.biller_user (id, user_id, biller_id) VALUES (:id, :u, :b)")
                .param("id", Ids.newId()).param("u", id).param("b", billerId).update();
        record Tokens(String accessToken) {
        }
        return client.post().uri("/api/v1/auth/login").body(Map.of("email", email, "password", TestUsers.PASSWORD))
                .exchange().returnResult(Tokens.class).getResponseBody().accessToken();
    }
}
