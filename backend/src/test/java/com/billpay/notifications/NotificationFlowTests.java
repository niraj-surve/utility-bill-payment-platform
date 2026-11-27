package com.billpay.notifications;

import static com.billpay.payments.PaymentTestSupport.BILLER;
import static com.billpay.payments.PaymentTestSupport.customerWithBill;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.billpay.TestcontainersConfiguration;
import com.billpay.billers.BillerPayResult;
import com.billpay.billers.BillerService;
import com.billpay.payments.PaymentTestSupport;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Phase 4 end to end: payment events become messages; bills get reminders that a payment cancels. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class NotificationFlowTests {

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    BillerService billers;

    @MockitoBean
    JavaMailSender mail;

    @BeforeEach
    void billerUp() {
        when(billers.isAvailable(any())).thenReturn(true);
        when(billers.name(any())).thenReturn("Mock Electricity Board");
    }

    @Test
    void aCompletedPaymentSendsAnInAppMessageAndAnEmail() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");
        when(billers.pay(eq(BILLER), eq(c.consumerNumber()), any(), any())).thenReturn(new BillerPayResult.Accepted("ER-1"));
        String paymentId = pay(c);
        UUID userId = userOf(c);

        await().atMost(Duration.ofSeconds(20)).until(() -> count(userId, "EMAIL", "SENT", "PAYMENT_COMPLETED") == 1);

        client.get().uri("/api/v1/notifications").header("Authorization", "Bearer " + c.token()).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.unread_count").isEqualTo(1)
                .jsonPath("$.items[0].title").isEqualTo("Your bill is paid")
                .jsonPath("$.items[0].link").isEqualTo("/payments/" + paymentId);

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, atLeastOnce()).send(sent.capture());
        SimpleMailMessage email = sent.getAllValues().stream().filter(m -> "Your bill is paid".equals(m.getSubject())).findFirst().orElseThrow();
        assertThat(email.getTo()).containsExactly(jdbc.sql("SELECT email FROM identity.app_user WHERE id = :u").param("u", userId)
                .query(String.class).single());
        assertThat(email.getText()).contains("₹1,845.00").contains("₹1,863.45");

        String itemId = jdbc.sql("SELECT id::text FROM notifications.notification WHERE user_id = :u AND channel = 'IN_APP'")
                .param("u", userId).query(String.class).single();
        client.post().uri("/api/v1/notifications/" + itemId + "/read").header("Authorization", "Bearer " + c.token())
                .exchange().expectStatus().isNoContent();
        client.get().uri("/api/v1/notifications").header("Authorization", "Bearer " + c.token()).exchange()
                .expectBody().jsonPath("$.unread_count").isEqualTo(0);
    }

    @Test
    void aFetchedBillGetsRemindersAndPayingItCancelsThem() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");   // due in 10 days

        await().atMost(Duration.ofSeconds(15)).until(() -> reminders(c.billId(), "PENDING") == 3);

        when(billers.pay(eq(BILLER), eq(c.consumerNumber()), any(), any())).thenReturn(new BillerPayResult.Accepted("ER-2"));
        pay(c);

        await().atMost(Duration.ofSeconds(20)).until(() -> reminders(c.billId(), "SKIPPED") == 3);
    }

    @Test
    void preferencesAreSavedAndValidated() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "100.00");

        client.get().uri("/api/v1/notification-preferences").header("Authorization", "Bearer " + c.token()).exchange()
                .expectBody().jsonPath("$.quiet_start").isEqualTo("21:00").jsonPath("$.reminders_enabled").isEqualTo(true);

        client.put().uri("/api/v1/notification-preferences").header("Authorization", "Bearer " + c.token())
                .body(Map.of("reminders_enabled", false, "quiet_start", "22:30", "quiet_end", "07:00", "time_zone", "Asia/Kolkata"))
                .exchange().expectStatus().isOk().expectBody().jsonPath("$.quiet_start").isEqualTo("22:30");

        client.put().uri("/api/v1/notification-preferences").header("Authorization", "Bearer " + c.token())
                .body(Map.of("reminders_enabled", true, "quiet_start", "22:30", "quiet_end", "07:00", "time_zone", "Mars/Olympus"))
                .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.errors[0].field").isEqualTo("time_zone");
    }

    private String pay(PaymentTestSupport.Customer c) {
        record Started(String id, Map<String, Object> checkout) {
        }
        Started started = client.post().uri("/api/v1/payments").header("Authorization", "Bearer " + c.token())
                .header("Idempotency-Key", "key-" + UUID.randomUUID())
                .body(Map.of("bill_id", c.billId(), "amount", new BigDecimal(jdbc.sql("SELECT amount FROM billing.bill WHERE id = :b")
                        .param("b", c.billId()).query(BigDecimal.class).single().toPlainString()).toPlainString()))
                .exchange().expectStatus().isCreated().returnResult(Started.class).getResponseBody();
        client.post().uri("/api/v1/dev/gateway/orders/" + started.checkout().get("order_id") + "/pay")
                .header("Authorization", "Bearer " + c.token()).exchange().expectStatus().isAccepted();
        return started.id();
    }

    private UUID userOf(PaymentTestSupport.Customer c) {
        return jdbc.sql("SELECT a.user_id FROM billing.bill b JOIN billing.biller_account a ON a.id = b.biller_account_id WHERE b.id = :b")
                .param("b", c.billId()).query(UUID.class).single();
    }

    private long count(UUID user, String channel, String status, String template) {
        return jdbc.sql("SELECT count(*) FROM notifications.notification WHERE user_id = :u AND channel = :c AND status = :s AND template = :t")
                .param("u", user).param("c", channel).param("s", status).param("t", template).query(Long.class).single();
    }

    private long reminders(UUID billId, String status) {
        return jdbc.sql("SELECT count(*) FROM notifications.reminder WHERE bill_id = :b AND status = :s")
                .param("b", billId).param("s", status).query(Long.class).single();
    }
}
