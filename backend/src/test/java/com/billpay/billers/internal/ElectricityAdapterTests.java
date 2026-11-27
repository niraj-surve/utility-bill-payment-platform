package com.billpay.billers.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.billpay.billers.BillFetchResult;
import com.billpay.billers.FetchedBill;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The adapter against a tiny fake electricity biller (Java's built-in HTTP server). The bill JSON
 * is exactly what the mock biller app returns, so the translation is tested on the real format.
 */
class ElectricityAdapterTests {

    static final String BILL_JSON = """
            {"consumerNo":"1000000001","customerName":"Asha Rao","billNo":"EB-202611-0001",\
            "billDate":"2026-11-17","dueDate":"2026-12-07","amountDue":1845.00,"status":"UNPAID","payable":true}""";

    HttpServer server;
    final AtomicReference<String> seenApiKey = new AtomicReference<>();
    final AtomicReference<String> seenQuery = new AtomicReference<>();

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void translatesTheBillersFormatIntoOurs() {
        ElectricityAdapter adapter = adapterAnswering(200, BILL_JSON);

        BillFetchResult result = adapter.fetchBill("1000000001");

        assertThat(result).isInstanceOf(BillFetchResult.Found.class);
        FetchedBill bill = ((BillFetchResult.Found) result).bill();
        assertThat(bill.billRef()).isEqualTo("EB-202611-0001");
        assertThat(bill.billDate()).isEqualTo(LocalDate.of(2026, 11, 17));
        assertThat(bill.dueDate()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(bill.amount()).isEqualTo(new BigDecimal("1845.00"));   // exact, scale 2
        assertThat(bill.status()).isEqualTo(FetchedBill.Status.UNPAID);
        assertThat(bill.payable()).isTrue();
        assertThat(bill.rawResponse()).isEqualTo(BILL_JSON);              // kept for traceability
        assertThat(seenApiKey.get()).isEqualTo("test-key");
        assertThat(seenQuery.get()).isEqualTo("consumer_number=1000000001");
    }

    @Test
    void wholeRupeeAmountsGetTwoDecimals() {
        ElectricityAdapter adapter = adapterAnswering(200, BILL_JSON.replace("1845.00", "980"));

        FetchedBill bill = ((BillFetchResult.Found) adapter.fetchBill("1000000001")).bill();

        assertThat(bill.amount()).isEqualTo(new BigDecimal("980.00"));
    }

    @Test
    void unknownConsumerIsADefiniteAnswer() {
        ElectricityAdapter adapter = adapterAnswering(404, """
                {"errorCode":"CONSUMER_NOT_FOUND","message":"No such consumer"}""");

        assertThat(adapter.fetchBill("9999999999")).isInstanceOf(BillFetchResult.ConsumerNotFound.class);
    }

    @Test
    void serverErrorIsAFailure() {
        ElectricityAdapter adapter = adapterAnswering(503, """
                {"errorCode":"TEMPORARILY_UNAVAILABLE","message":"Billing system busy"}""");

        assertThatThrownBy(() -> adapter.fetchBill("1000000001")).isInstanceOf(BillerCallException.class);
    }

    @Test
    void anAmountWithMoreThanTwoDecimalsIsRejected() {
        ElectricityAdapter adapter = adapterAnswering(200, BILL_JSON.replace("1845.00", "1845.005"));

        assertThatThrownBy(() -> adapter.fetchBill("1000000001")).isInstanceOf(BillerCallException.class);
    }

    @Test
    void unreadableAnswerIsAFailure() {
        ElectricityAdapter adapter = adapterAnswering(200, "<html>maintenance</html>");

        assertThatThrownBy(() -> adapter.fetchBill("1000000001")).isInstanceOf(BillerCallException.class);
    }

    private ElectricityAdapter adapterAnswering(int status, String body) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/electricity/bills", exchange -> {
            seenApiKey.set(exchange.getRequestHeaders().getFirst("X-Api-Key"));
            seenQuery.set(exchange.getRequestURI().getQuery());
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/electricity";
        return new ElectricityAdapter(new BillerConnectionProperties.Connection(baseUrl, "test-key", Duration.ofSeconds(2)));
    }
}
