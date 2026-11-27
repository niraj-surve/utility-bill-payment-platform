package com.billpay.payments;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.billpay.TestUsers;
import com.billpay.billers.BillFetchResult;
import com.billpay.billers.BillerService;
import com.billpay.billers.FetchedBill;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Sets up a signed-in customer with a linked account and one bill, with the biller scripted by Mockito. */
public final class PaymentTestSupport {

    public static final UUID BILLER = UUID.fromString("019ac400-0000-7000-8000-000000000001");

    public record Customer(String token, UUID billId, String consumerNumber) {
    }

    private PaymentTestSupport() {
    }

    public static Customer customerWithBill(RestTestClient client, JdbcClient jdbc, BillerService billers,
            String amount, boolean payable, FetchedBill.Status status) {
        String token = TestUsers.customerToken(client);
        String number = String.valueOf(1_000_000_000L + (long) (Math.random() * 8_999_999_999L));
        FetchedBill bill = new FetchedBill("EB-TEST-" + UUID.randomUUID().toString().substring(0, 8), LocalDate.now().minusDays(10), LocalDate.now().plusDays(10),
                new BigDecimal(amount), status, payable, "{}");
        when(billers.fetchBill(eq(BILLER), eq(number))).thenReturn(new BillFetchResult.Found(bill));
        String accountId = client.post().uri("/api/v1/biller-accounts")
                .header("Authorization", "Bearer " + token)
                .body(Map.of("biller_id", BILLER, "consumer_number", number))
                .exchange()
                .expectStatus().isCreated()
                .returnResult().getResponseHeaders().getLocation().getPath()
                .replace("/api/v1/biller-accounts/", "");
        UUID billId = jdbc.sql("SELECT id FROM billing.bill WHERE biller_account_id = CAST(:id AS uuid)")
                .param("id", accountId).query(UUID.class).single();
        return new Customer(token, billId, number);
    }

    public static Customer customerWithBill(RestTestClient client, JdbcClient jdbc, BillerService billers, String amount) {
        return customerWithBill(client, jdbc, billers, amount, true, FetchedBill.Status.UNPAID);
    }

    /** Makes the biller look healthy for any number (used where the test does not care). */
    public static void billerHealthy(BillerService billers) {
        when(billers.isAvailable(any())).thenReturn(true);
    }
}
