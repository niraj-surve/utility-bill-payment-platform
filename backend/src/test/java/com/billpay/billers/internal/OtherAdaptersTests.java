package com.billpay.billers.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.billpay.billers.BillFetchResult;
import com.billpay.billers.BillerPayResult;
import com.billpay.billers.BillerStatusResult;
import com.billpay.billers.FetchedBill;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The water (XML) and broadband (own JSON, rate limited, async) adapters against fake billers. */
class OtherAdaptersTests {

    final BillerCallExecutor executor = new BillerCallExecutor(new BillerConnectionProperties.Resilience(
            Duration.ofSeconds(2), 50, 10, 10, Duration.ofSeconds(30), 5));
    HttpServer server;

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void waterBillIsReadFromXml() {
        WaterAdapter water = new WaterAdapter(connection(Map.of("/water/bills", new Reply(200, """
                <?xml version="1.0" encoding="UTF-8"?>
                <bill><consumer>2000000001</consumer><name>Asha Rao</name><billNumber>WB-2026-11-01-001</billNumber>
                <issued>2026-11-01</issued><due>2026-12-09</due><amount currency="INR">540</amount>
                <status>DUE</status><asOf>2026-11-27</asOf></bill>""")), "/water"));

        FetchedBill bill = ((BillFetchResult.Found) water.fetchBill("2000000001")).bill();

        assertThat(bill.billRef()).isEqualTo("WB-2026-11-01-001");
        assertThat(bill.amount()).isEqualTo(new BigDecimal("540.00"));
        assertThat(bill.dueDate()).isEqualTo(LocalDate.of(2026, 12, 9));
        assertThat(bill.status()).isEqualTo(FetchedBill.Status.UNPAID);
        assertThat(bill.rawResponse()).contains("<billNumber>");
    }

    @Test
    void waterRefusalAndReceipt() {
        WaterAdapter water = new WaterAdapter(connection(Map.of("/water/payments", new Reply(422,
                "<?xml version=\"1.0\"?><error><code>WRONG_AMOUNT</code></error>")), "/water"));

        assertThat(water.pay("2000000001", new BigDecimal("1.00"), "ref-1")).isEqualTo(new BillerPayResult.Rejected("WRONG_AMOUNT"));
    }

    @Test
    void broadbandInvoiceUsesItsOwnFieldNames() {
        BroadbandAdapter broadband = new BroadbandAdapter(connection(Map.of("/broadband/accounts/BB10000001/invoice", new Reply(200, """
                {"account_ref":"BB10000001","holder":"Asha Rao","plan":"Fibre 100","invoice_id":"INV-10000001-12",
                 "invoice_date":"2026-11-21","due_on":"2026-12-06","outstanding":{"value":"799.00","currency":"INR"},"state":"OPEN"}""")),
                "/broadband"));

        FetchedBill bill = ((BillFetchResult.Found) broadband.fetchBill("BB10000001")).bill();

        assertThat(bill.billRef()).isEqualTo("INV-10000001-12");
        assertThat(bill.amount()).isEqualTo(new BigDecimal("799.00"));
        assertThat(bill.payable()).isTrue();
    }

    @Test
    void aPendingBroadbandPaymentIsUnknownUntilConfirmed() {
        BroadbandAdapter broadband = new BroadbandAdapter(connection(Map.of(
                "/broadband/payments", new Reply(202, "{\"txn_id\":\"TXN9001\",\"state\":\"PENDING\"}")), "/broadband"));

        assertThat(broadband.pay("BB10000001", new BigDecimal("799.00"), "ref-2")).isEqualTo(new BillerPayResult.Unknown("PENDING_CALLBACK"));
    }

    @Test
    void broadbandRateLimitIsKnownNotProcessed() {
        BroadbandAdapter broadband = new BroadbandAdapter(connection(Map.of(
                "/broadband/payments", new Reply(429, "{\"error\":\"rate_limited\"}")), "/broadband"));

        BillerPayResult result = executor.call("MOCK_BROADBAND", () -> broadband.pay("BB10000001", new BigDecimal("799.00"), "ref-3"),
                DefaultBillerService::payFailure);

        assertThat(result).isInstanceOf(BillerPayResult.NotProcessed.class);
    }

    @Test
    void broadbandStatusSuccess() {
        BroadbandAdapter broadband = new BroadbandAdapter(connection(Map.of("/broadband/payments", new Reply(200,
                "{\"txn_id\":\"TXN9001\",\"merchant_ref\":\"ref-4\",\"amount\":{\"value\":\"799.00\"},\"state\":\"SUCCESS\"}")), "/broadband"));

        assertThat(broadband.status("ref-4")).isEqualTo(new BillerStatusResult.Accepted(new BigDecimal("799.00"), "TXN9001"));
    }

    record Reply(int status, String body) {
    }

    private BillerConnectionProperties.Connection connection(Map<String, Reply> routes, String basePath) {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        routes.forEach((path, reply) -> server.createContext(path, exchange -> {
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }));
        server.start();
        return new BillerConnectionProperties.Connection("http://127.0.0.1:" + server.getAddress().getPort() + basePath, "k",
                Duration.ofSeconds(2));
    }
}
