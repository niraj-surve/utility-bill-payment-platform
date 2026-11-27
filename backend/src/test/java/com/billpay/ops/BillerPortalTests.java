package com.billpay.ops;

import static com.billpay.payments.PaymentTestSupport.BILLER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.billpay.TestUsers;
import com.billpay.TestcontainersConfiguration;
import com.billpay.billers.BillerPayResult;
import com.billpay.billers.BillerService;
import com.billpay.payments.PaymentTestSupport;
import com.billpay.shared.Ids;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/** The biller portal: own payments and settlements only (NFR-11), with a CSV report. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class BillerPortalTests {

    static final UUID WATER = UUID.fromString("019ac400-0000-7000-8000-000000000002");

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PasswordEncoder encoder;

    @MockitoBean
    BillerService billers;

    @Test
    void aBillerSeesItsOwnPaymentsAndSettlementsButNoOtherBillers() {
        when(billers.isAvailable(any())).thenReturn(true);
        when(billers.name(any())).thenReturn("Mock Electricity Board");
        PaymentTestSupport.Customer c = PaymentTestSupport.customerWithBill(client, jdbc, billers, "1845.00");
        when(billers.pay(eq(BILLER), eq(c.consumerNumber()), any(), any())).thenReturn(new BillerPayResult.Accepted("ER-9"));
        record Started(String id, Map<String, Object> checkout) {
        }
        Started started = client.post().uri("/api/v1/payments").header("Authorization", "Bearer " + c.token())
                .header("Idempotency-Key", "key-" + UUID.randomUUID()).body(Map.of("bill_id", c.billId(), "amount", "1845.00"))
                .exchange().returnResult(Started.class).getResponseBody();
        client.post().uri("/api/v1/dev/gateway/orders/" + started.checkout().get("order_id") + "/pay")
                .header("Authorization", "Bearer " + c.token()).exchange().expectStatus().isAccepted();
        await().atMost(Duration.ofSeconds(15)).until(() -> "COMPLETED".equals(jdbc.sql("SELECT state FROM payments.payment WHERE id = CAST(:id AS uuid)")
                .param("id", started.id()).query(String.class).single()));

        String electricity = billerUser(BILLER);
        String water = billerUser(WATER);

        client.get().uri("/api/v1/biller/payments").header("Authorization", "Bearer " + electricity).exchange()
                .expectBody().jsonPath("$.items[?(@.id == '" + started.id() + "')].amount").isEqualTo(java.util.List.of("1845.00"));
        client.get().uri("/api/v1/biller/payments").header("Authorization", "Bearer " + water).exchange()
                .expectBody().jsonPath("$.items[?(@.id == '" + started.id() + "')]").isEmpty();

        String csv = client.get().uri("/api/v1/biller/settlements").header("Authorization", "Bearer " + electricity)
                .header("Accept", "text/csv").exchange().expectStatus().isOk()
                .expectBody(String.class).returnResult().getResponseBody();
        assertThat(csv).startsWith("date,payments,amount_inr\n").contains("total,,");
        String waterTotal = client.get().uri("/api/v1/biller/settlements").header("Authorization", "Bearer " + water).exchange()
                .returnResult(Map.class).getResponseBody().get("total").toString();
        assertThat(waterTotal).isEqualTo("0.00");

        client.get().uri("/api/v1/biller/payments").header("Authorization", "Bearer " + c.token()).exchange().expectStatus().isForbidden();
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
