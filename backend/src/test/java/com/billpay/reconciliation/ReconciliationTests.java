package com.billpay.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.billpay.TestUsers;
import com.billpay.TestcontainersConfiguration;
import com.billpay.billers.BillerService;
import com.billpay.billers.BillerStatusResult;
import com.billpay.shared.Ids;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Reconciliation finds exactly the inconsistencies that were planted (Definition of done). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(TestcontainersConfiguration.class)
class ReconciliationTests {

    /** A different day in the past for every run, so other tests' payments never mix in. */
    static final AtomicInteger DAY = new AtomicInteger();

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PasswordEncoder encoder;

    @MockitoBean
    BillerService billers;

    @Test
    void findsEachPlantedInconsistencyAndNothingElse() {
        LocalDate day = LocalDate.of(2020, 1, 1).plusDays(DAY.incrementAndGet());
        UUID matched = payment(day, "COMPLETED", true, List.of("CAPTURE", "BILLER_PAY", "FEE"));
        UUID missingAtBiller = payment(day, "COMPLETED", true, List.of("CAPTURE", "BILLER_PAY", "FEE"));
        UUID missingLedger = payment(day, "GATEWAY_PAID", true, List.of());
        UUID paidAfterFailed = payment(day, "FAILED", true, List.of());
        UUID refundedButKept = payment(day, "REFUNDED", true, List.of("CAPTURE", "REFUND", "REFUND_SETTLED"));
        when(billers.status(any(), eq(matched.toString()))).thenReturn(new BillerStatusResult.Accepted(new BigDecimal("1845.00"), "ER-1"));
        when(billers.status(any(), eq(missingAtBiller.toString()))).thenReturn(new BillerStatusResult.NotFound());
        when(billers.status(any(), eq(refundedButKept.toString()))).thenReturn(new BillerStatusResult.Accepted(new BigDecimal("1845.00"), "ER-2"));

        String supervisor = TestUsers.tokenForRole(client, jdbc, encoder, "SUPERVISOR");
        String runId = trigger(supervisor, day).expectStatus().isAccepted().returnResult(Map.class).getResponseBody().get("id").toString();
        await().atMost(Duration.ofSeconds(15)).until(() -> "COMPLETED".equals(runStatus(runId)));

        assertThat(result(runId, matched)).isEqualTo("MATCHED");
        assertThat(result(runId, missingAtBiller)).isEqualTo("MISSING_AT_BILLER");
        assertThat(result(runId, missingLedger)).isEqualTo("MISSING_LEDGER_ENTRY");
        assertThat(result(runId, paidAfterFailed)).isEqualTo("MISSING_LEDGER_ENTRY");
        assertThat(result(runId, refundedButKept)).isEqualTo("REFUNDED_BUT_BILLER_PAID");
        assertThat(jdbc.sql("SELECT mismatch_count FROM reconciliation.recon_run WHERE id = CAST(:id AS uuid)").param("id", runId)
                .query(Integer.class).single()).isEqualTo(4);

        // The same date again: the same run, not a second one.
        trigger(supervisor, day).expectStatus().isAccepted().expectBody().jsonPath("$.id").isEqualTo(runId);
    }

    @Test
    void anOperatorResolvesAnItemWithANoteButCannotStartARun() {
        LocalDate day = LocalDate.of(2020, 1, 1).plusDays(DAY.incrementAndGet());
        UUID missingLedger = payment(day, "GATEWAY_PAID", true, List.of());
        String supervisor = TestUsers.tokenForRole(client, jdbc, encoder, "SUPERVISOR");
        String operator = TestUsers.tokenForRole(client, jdbc, encoder, "OPERATOR");

        trigger(operator, day).expectStatus().isForbidden();
        String runId = trigger(supervisor, day).expectStatus().isAccepted().returnResult(Map.class).getResponseBody().get("id").toString();
        await().atMost(Duration.ofSeconds(15)).until(() -> "COMPLETED".equals(runStatus(runId)));
        String itemId = jdbc.sql("SELECT id::text FROM reconciliation.recon_item WHERE run_id = CAST(:r AS uuid) AND payment_id = :p")
                .param("r", runId).param("p", missingLedger).query(String.class).single();

        client.get().uri("/api/v1/ops/queue").header("Authorization", "Bearer " + operator).exchange()
                .expectBody().jsonPath("$.reconciliation_exceptions[?(@.item_id == '" + itemId + "')]").exists();
        client.post().uri("/api/v1/ops/reconciliation/items/" + itemId + "/resolution").header("Authorization", "Bearer " + operator)
                .body(Map.of("status", "RESOLVED", "note", "Posted the missing capture by correction")).exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("RESOLVED");
        assertThat(jdbc.sql("SELECT count(*) FROM audit.audit_event WHERE action = 'RECONCILIATION_ITEM_RESOLVED' AND entity_id = :id")
                .param("id", itemId).query(Long.class).single()).isEqualTo(1);
    }

    private RestTestClient.ResponseSpec trigger(String token, LocalDate day) {
        return client.post().uri("/api/v1/ops/reconciliation/runs").header("Authorization", "Bearer " + token)
                .body(Map.of("run_date", day.toString())).exchange();
    }

    private UUID payment(LocalDate day, String state, boolean gatewayPaid, List<String> postings) {
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO payments.payment (id, user_id, bill_id, biller_id, amount, fee, state, idempotency_key, request_hash,
                                              state_entered_at, created_at)
                VALUES (:id, :u, :b, :biller, 1845.00, 18.45, :state, :key, 'h', now(), CAST(:at AS timestamptz))
                """).param("id", id).param("u", UUID.randomUUID()).param("b", UUID.randomUUID()).param("biller", UUID.randomUUID())
                .param("state", state).param("key", "k-" + id).param("at", day + "T12:00:00+05:30").update();
        jdbc.sql("""
                INSERT INTO payments.gateway_order (id, payment_id, razorpay_order_id, amount_paise, status)
                VALUES (:gid, :id, :o, 186345, :s)
                """).param("gid", Ids.newId()).param("id", id).param("o", "order_" + id).param("s", gatewayPaid ? "PAID" : "CREATED").update();
        Map<String, String[]> legs = Map.of(
                "CAPTURE", new String[] {"GATEWAY_CLEARING", "USER_FUNDS", "1863.45"},
                "BILLER_PAY", new String[] {"USER_FUNDS", "BILLER_PAYABLE", "1845.00"},
                "FEE", new String[] {"USER_FUNDS", "PLATFORM_FEE", "18.45"},
                "REFUND", new String[] {"USER_FUNDS", "REFUND_CLEARING", "1863.45"},
                "REFUND_SETTLED", new String[] {"REFUND_CLEARING", "GATEWAY_CLEARING", "1863.45"});
        for (String kind : postings) {
            String[] leg = legs.get(kind);
            jdbc.sql("""
                    WITH tx AS (INSERT INTO ledger.ledger_transaction (id, payment_id, kind, memo) VALUES (:tx, :id, :kind, 'test') RETURNING id)
                    INSERT INTO ledger.ledger_entry (transaction_id, account_id, amount, side)
                    SELECT tx.id, a.id, CAST(:amount AS numeric), CASE a.code WHEN :debit THEN 'DEBIT' ELSE 'CREDIT' END
                    FROM tx, ledger.ledger_account a WHERE a.code IN (:debit, :credit)
                    """).param("tx", Ids.newId()).param("id", id).param("kind", kind).param("debit", leg[0]).param("credit", leg[1])
                    .param("amount", leg[2]).update();
        }
        return id;
    }

    private String runStatus(String runId) {
        return jdbc.sql("SELECT status FROM reconciliation.recon_run WHERE id = CAST(:id AS uuid)").param("id", runId).query(String.class).single();
    }

    private String result(String runId, UUID payment) {
        return jdbc.sql("SELECT result FROM reconciliation.recon_item WHERE run_id = CAST(:r AS uuid) AND payment_id = :p")
                .param("r", runId).param("p", payment).query(String.class).single();
    }
}
