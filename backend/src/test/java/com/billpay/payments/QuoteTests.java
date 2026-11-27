package com.billpay.payments;

import static com.billpay.payments.PaymentTestSupport.customerWithBill;

import com.billpay.TestUsers;
import com.billpay.TestcontainersConfiguration;
import com.billpay.billers.BillerService;
import com.billpay.billers.FetchedBill;
import com.billpay.shared.Ids;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/** GET /bills/{id}/quote: amount, 1% fee and total, plus every rule that would stop the payment. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class QuoteTests {

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    BillerService billers;

    @Test
    void quotesTheBillAmountTheOnePercentFeeAndTheTotal() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");

        quote(c.token(), c.billId()).expectStatus().isOk()
                .expectBody()
                .jsonPath("$.amount").isEqualTo("1845.00")
                .jsonPath("$.fee").isEqualTo("18.45")
                .jsonPath("$.total").isEqualTo("1863.45")
                .jsonPath("$.currency").isEqualTo("INR");
    }

    @Test
    void aBillAboveFiftyThousandCannotBePaidOnline() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "75000.00");

        quote(c.token(), c.billId()).expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.code").isEqualTo("AMOUNT_OUT_OF_RANGE");
    }

    @Test
    void theDailyLimitCountsTodaysPaymentsThatDidNotFail() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "2000.00");
        UUID userId = jdbc.sql("SELECT user_id FROM billing.biller_account a JOIN billing.bill b ON b.biller_account_id = a.id WHERE b.id = :id")
                .param("id", c.billId()).query(UUID.class).single();
        insertPayment(userId, "49000.00", "COMPLETED");
        insertPayment(userId, "49500.00", "REFUND_PENDING");
        insertPayment(userId, "40000.00", "FAILED");   // failed payments do not count

        // 49,000 + 49,500 + 2,000 = 1,00,500: above the daily limit.
        quote(c.token(), c.billId()).expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.code").isEqualTo("AMOUNT_OUT_OF_RANGE");
    }

    @Test
    void aBillTheBillerMarkedNotPayableIsRefused() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "980.00", false, FetchedBill.Status.UNPAID);

        quote(c.token(), c.billId()).expectStatus().isEqualTo(422)
                .expectBody().jsonPath("$.code").isEqualTo("BILL_NOT_PAYABLE");
    }

    @Test
    void aPaidBillIsRefused() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1210.00", false, FetchedBill.Status.PAID);

        quote(c.token(), c.billId()).expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.code").isEqualTo("BILL_ALREADY_PAID");
    }

    @Test
    void someoneElsesBillLooksLikeItDoesNotExist() {
        PaymentTestSupport.Customer c = customerWithBill(client, jdbc, billers, "1845.00");

        quote(TestUsers.customerToken(client), c.billId()).expectStatus().isNotFound();
    }

    private RestTestClient.ResponseSpec quote(String token, UUID billId) {
        return client.get().uri("/api/v1/bills/" + billId + "/quote")
                .header("Authorization", "Bearer " + token)
                .exchange();
    }

    private void insertPayment(UUID userId, String amount, String state) {
        jdbc.sql("""
                INSERT INTO payments.payment (id, user_id, bill_id, biller_id, amount, fee, state, idempotency_key,
                                              request_hash, state_entered_at)
                VALUES (:id, :userId, :billId, :billerId, :amount, 0, :state, :key, 'h', now())
                """)
                .param("id", Ids.newId()).param("userId", userId).param("billId", UUID.randomUUID())
                .param("billerId", PaymentTestSupport.BILLER).param("amount", new BigDecimal(amount))
                .param("state", state).param("key", UUID.randomUUID().toString())
                .update();
    }
}
