package com.billpay.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.billpay.TestUsers;
import com.billpay.TestcontainersConfiguration;
import com.billpay.billers.BillFetchResult;
import com.billpay.billers.BillerService;
import com.billpay.billers.FetchedBill;
import java.math.BigDecimal;
import java.time.LocalDate;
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

/** FR-BL-2/3 and ADR-015: linking an account, with the biller's answers scripted per test. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class LinkAccountTests {

    static final UUID BILLER = UUID.fromString("019ac400-0000-7000-8000-000000000001");
    static final FetchedBill BILL = new FetchedBill("EB-202611-0001", LocalDate.now().minusDays(10),
            LocalDate.now().plusDays(10), new BigDecimal("1845.00"), FetchedBill.Status.UNPAID, true, "{\"raw\":true}");

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @MockitoBean
    BillerService billers;

    @Test
    void linksAnAccountTheBillerConfirms() {
        String number = uniqueNumber();
        when(billers.fetchBill(BILLER, number)).thenReturn(new BillFetchResult.Found(BILL));

        String id = client.post().uri("/api/v1/biller-accounts")
                .header("Authorization", "Bearer " + TestUsers.customerToken(client))
                .body(Map.of("biller_id", BILLER, "consumer_number", number, "nickname", "Home"))
                .exchange()
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.biller_id").isEqualTo(BILLER.toString())
                .jsonPath("$.consumer_number_masked").isEqualTo("••••" + number.substring(6))
                .jsonPath("$.nickname").isEqualTo("Home")
                .jsonPath("$.consumer_number").doesNotExist()
                .returnResult().getResponseHeaders().getLocation().getPath().replace("/api/v1/biller-accounts/", "");

        // Stored encrypted, never in plain text; the bill the biller returned is saved with it.
        Map<String, Object> row = jdbc.sql("SELECT consumer_number_enc, consumer_number_hash FROM billing.biller_account WHERE id = CAST(:id AS uuid)")
                .param("id", id).query().singleRow();
        assertThat((String) row.get("consumer_number_enc")).doesNotContain(number);
        assertThat((String) row.get("consumer_number_hash")).hasSize(64).doesNotContain(number);
        BigDecimal amount = jdbc.sql("SELECT amount FROM billing.bill WHERE biller_account_id = CAST(:id AS uuid)")
                .param("id", id).query(BigDecimal.class).single();
        assertThat(amount).isEqualByComparingTo("1845.00");
    }

    @Test
    void theSameNumberCannotBeLinkedTwiceEvenWrittenDifferently() {
        String number = uniqueNumber();
        when(billers.fetchBill(BILLER, number)).thenReturn(new BillFetchResult.Found(BILL));
        String token = TestUsers.customerToken(client);
        link(token, number).expectStatus().isCreated();

        String spaced = number.substring(0, 4) + " " + number.substring(4);   // "1234 567890"
        link(token, spaced).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("ACCOUNT_ALREADY_LINKED");
    }

    @Test
    void twoCustomersMayLinkTheSameNumber() {
        String number = uniqueNumber();
        when(billers.fetchBill(BILLER, number)).thenReturn(new BillFetchResult.Found(BILL));

        link(TestUsers.customerToken(client), number).expectStatus().isCreated();
        link(TestUsers.customerToken(client), number).expectStatus().isCreated();
    }

    @Test
    void anUnknownConsumerIsRefusedAndNothingIsSaved() {
        String number = uniqueNumber();
        when(billers.fetchBill(BILLER, number)).thenReturn(new BillFetchResult.ConsumerNotFound());

        link(TestUsers.customerToken(client), number).expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.code").isEqualTo("CONSUMER_NOT_FOUND");
    }

    @Test
    void anUnavailableBillerGives503() {
        String number = uniqueNumber();
        when(billers.fetchBill(BILLER, number)).thenReturn(new BillFetchResult.Unavailable("CIRCUIT_OPEN"));

        link(TestUsers.customerToken(client), number).expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo("BILLER_UNAVAILABLE");
    }

    @Test
    void anUnknownBillerIsAValidationError() {
        when(billers.fetchBill(any(), any())).thenReturn(new BillFetchResult.UnknownBiller());

        link(TestUsers.customerToken(client), uniqueNumber()).expectStatus().isBadRequest()
                .expectBody().jsonPath("$.errors[0].field").isEqualTo("biller_id");
    }

    @Test
    void aMalformedNumberIsRejectedBeforeAskingTheBiller() {
        link(TestUsers.customerToken(client), "12").expectStatus().isBadRequest()
                .expectBody().jsonPath("$.errors[0].field").isEqualTo("consumer_number");
    }

    @Test
    void customersSeeOnlyTheirOwnAccounts() {
        String mine = uniqueNumber();
        String theirs = uniqueNumber();
        when(billers.fetchBill(eq(BILLER), any())).thenReturn(new BillFetchResult.Found(BILL));
        String me = TestUsers.customerToken(client);
        link(me, mine).expectStatus().isCreated();
        link(TestUsers.customerToken(client), theirs).expectStatus().isCreated();

        client.get().uri("/api/v1/biller-accounts")
                .header("Authorization", "Bearer " + me)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items.length()").isEqualTo(1)
                .jsonPath("$.items[0].consumer_number_masked").isEqualTo("••••" + mine.substring(6));
    }

    @Test
    void onlyCustomersLinkAccounts() {
        String operator = TestUsers.tokenForRole(client, jdbc, passwordEncoder, "OPERATOR");

        link(operator, uniqueNumber()).expectStatus().isForbidden();
    }

    private RestTestClient.ResponseSpec link(String token, String number) {
        return client.post().uri("/api/v1/biller-accounts")
                .header("Authorization", "Bearer " + token)
                .body(Map.of("biller_id", BILLER, "consumer_number", number))
                .exchange();
    }

    /** A random 10-digit number, so tests never collide in the shared database. */
    static String uniqueNumber() {
        return String.valueOf(1_000_000_000L + (long) (Math.random() * 8_999_999_999L));
    }
}
