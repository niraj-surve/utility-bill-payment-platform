package com.billpay.billing;

import static com.billpay.billing.LinkAccountTests.BILL;
import static com.billpay.billing.LinkAccountTests.BILLER;
import static com.billpay.billing.LinkAccountTests.uniqueNumber;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.billpay.TestUsers;
import com.billpay.TestcontainersConfiguration;
import com.billpay.billers.BillFetchResult;
import com.billpay.billers.BillerService;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/** FR-BF-1 to FR-BF-3: bills fetched through the biller, cached 5 minutes, refreshable. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class BillFetchTests {

    @Autowired
    RestTestClient client;

    @Autowired
    StringRedisTemplate redis;

    @MockitoBean
    BillerService billers;

    String token;
    String number;
    String accountId;

    /** Each test starts with a freshly linked account: the biller has been asked once. */
    @BeforeEach
    void linkAnAccount() {
        token = TestUsers.customerToken(client);
        number = uniqueNumber();
        when(billers.fetchBill(BILLER, number)).thenReturn(new BillFetchResult.Found(BILL));
        accountId = client.post().uri("/api/v1/biller-accounts")
                .header("Authorization", "Bearer " + token)
                .body(Map.of("biller_id", BILLER, "consumer_number", number))
                .exchange()
                .expectStatus().isCreated()
                .returnResult().getResponseHeaders().getLocation().getPath()
                .replace("/api/v1/biller-accounts/", "");
    }

    @Test
    void withinFiveMinutesBillsComeFromTheCacheWithoutCallingTheBiller() {
        bills().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.from_cache").isEqualTo(true)
                .jsonPath("$.biller_status").isEqualTo("AVAILABLE")
                .jsonPath("$.items[0].bill_ref").isEqualTo("EB-202611-0001")
                .jsonPath("$.items[0].amount").isEqualTo("1845.00")          // a string, exactly two decimals
                .jsonPath("$.items[0].currency").isEqualTo("INR")
                .jsonPath("$.items[0].status").isEqualTo("UNPAID");

        verify(billers, times(1)).fetchBill(BILLER, number);   // only the call made while linking
    }

    @Test
    void afterFiveMinutesTheBillerIsAskedAgain() {
        expireCache();
        bills().expectStatus().isOk().expectBody().jsonPath("$.from_cache").isEqualTo(false);

        verify(billers, times(2)).fetchBill(BILLER, number);
    }

    @Test
    void refreshAlwaysAsksTheBillerAndSavesTheNewAmount() {
        when(billers.fetchBill(BILLER, number)).thenReturn(new BillFetchResult.Found(
                new com.billpay.billers.FetchedBill(BILL.billRef(), BILL.billDate(), BILL.dueDate(),
                        new BigDecimal("1900.50"), BILL.status(), true, "{}")));

        refresh().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.from_cache").isEqualTo(false)
                .jsonPath("$.items.length()").isEqualTo(1)                 // updated in place, not duplicated
                .jsonPath("$.items[0].amount").isEqualTo("1900.50");

        verify(billers, times(2)).fetchBill(BILLER, number);
    }

    @Test
    void whenTheBillerIsDownSavedBillsAreStillShownAndMarkedUnavailable() {
        expireCache();
        when(billers.fetchBill(BILLER, number)).thenReturn(new BillFetchResult.Unavailable("CIRCUIT_OPEN"));

        bills().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.biller_status").isEqualTo("UNAVAILABLE")
                .jsonPath("$.items[0].amount").isEqualTo("1845.00");
    }

    @Test
    void refreshWhileTheBillerIsDownIs503() {
        when(billers.fetchBill(BILLER, number)).thenReturn(new BillFetchResult.Unavailable("TIMEOUT"));

        refresh().expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo("BILLER_UNAVAILABLE");
    }

    @Test
    void refreshIsRateLimited() {
        for (int i = 0; i < 5; i++) {
            refresh().expectStatus().isOk();
        }
        refresh().expectStatus().isEqualTo(429)
                .expectBody().jsonPath("$.code").isEqualTo("RATE_LIMITED");
    }

    @Test
    void someoneElsesAccountLooksLikeItDoesNotExist() {
        client.get().uri("/api/v1/biller-accounts/" + accountId + "/bills")
                .header("Authorization", "Bearer " + TestUsers.customerToken(client))
                .exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.code").isEqualTo("NOT_FOUND");
    }

    private RestTestClient.ResponseSpec bills() {
        return client.get().uri("/api/v1/biller-accounts/" + accountId + "/bills")
                .header("Authorization", "Bearer " + token)
                .exchange();
    }

    private RestTestClient.ResponseSpec refresh() {
        return client.post().uri("/api/v1/biller-accounts/" + accountId + "/bills/refresh")
                .header("Authorization", "Bearer " + token)
                .exchange();
    }

    /** Same effect as waiting 5 minutes: the "fetched recently" key is gone. */
    private void expireCache() {
        redis.delete("billpay:bills:fresh:" + accountId);
    }
}
