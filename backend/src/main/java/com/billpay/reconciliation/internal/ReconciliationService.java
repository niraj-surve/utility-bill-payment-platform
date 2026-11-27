package com.billpay.reconciliation.internal;

import com.billpay.audit.Audit;
import com.billpay.ledger.Ledger;
import com.billpay.payments.PaymentQueries;
import com.billpay.scheduler.JobHandler;
import com.billpay.scheduler.Jobs;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import com.billpay.shared.Ids;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Daily reconciliation. A run is idempotent per date: asking again returns the same run. It runs
 * as a job (outside any transaction, since it asks the billers), and every mismatch becomes an OPEN
 * item an operator resolves or escalates, with an audited note.
 */
@Service
class ReconciliationService implements JobHandler {

    static final String RECON_RUN = "RECONCILIATION_RUN";
    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    record Run(UUID id, LocalDate runDate, String status, int paymentCount, int mismatchCount, String triggeredBy,
            Instant startedAt, Instant finishedAt) {
    }

    record Item(UUID id, UUID runId, UUID paymentId, String result, BigDecimal gatewayAmount, BigDecimal ledgerAmount,
            BigDecimal billerAmount, String detail, String status, String resolution, String resolvedBy) {
    }

    private final JdbcClient jdbc;
    private final PaymentQueries payments;
    private final Ledger ledger;
    private final Reconciler reconciler;
    private final Jobs jobs;
    private final Audit audit;
    private final TransactionTemplate transaction;
    private final Clock clock;

    ReconciliationService(JdbcClient jdbc, PaymentQueries payments, Ledger ledger, Reconciler reconciler, Jobs jobs, Audit audit,
            TransactionTemplate transaction, Clock clock) {
        this.jdbc = jdbc;
        this.payments = payments;
        this.ledger = ledger;
        this.reconciler = reconciler;
        this.jobs = jobs;
        this.audit = audit;
        this.transaction = transaction;
        this.clock = clock;
    }

    /** Every night at 02:00 India time: reconcile yesterday. */
    @Scheduled(cron = "0 0 2 * * *", zone = "Asia/Kolkata")
    void nightly() {
        start(LocalDate.now(clock.withZone(INDIA)).minusDays(1), "SYSTEM");
    }

    /** Creates the run for this date if there is none, and its job; returns the run either way. */
    Run start(LocalDate day, String triggeredBy) {
        transaction.executeWithoutResult(status -> {
            UUID id = Ids.newId();
            int created = jdbc.sql("""
                    INSERT INTO reconciliation.recon_run (id, run_date, status, triggered_by) VALUES (:id, :day, 'RUNNING', :by)
                    ON CONFLICT (run_date) DO NOTHING
                    """).param("id", id).param("day", day).param("by", triggeredBy).update();
            if (created == 1) {
                jobs.schedule(RECON_RUN, "recon:" + day, Map.of("run_id", id.toString(), "day", day.toString()), clock.instant(), 3);
                audit.record(new Audit.Actor(triggeredBy, "SYSTEM".equals(triggeredBy) ? "SYSTEM" : "SUPERVISOR", null),
                        "RECONCILIATION_STARTED", "RECON_RUN", id.toString(), Map.of("run_date", day.toString()));
            }
        });
        return runForDate(day);
    }

    @Override
    public String type() {
        return RECON_RUN;
    }

    @Override
    public Result handle(Job job) {
        UUID runId = UUID.fromString(job.payload().get("run_id"));
        LocalDate day = LocalDate.parse(job.payload().get("day"));
        List<PaymentQueries.ReconciliationView> dayPayments = payments.forReconciliation(day);
        int mismatches = 0;
        for (PaymentQueries.ReconciliationView p : dayPayments) {
            Reconciler.Finding f = reconciler.check(p);
            if (!f.result().equals("MATCHED")) {
                mismatches++;
            }
            insertItem(runId, p.id(), f);
        }
        for (UUID tx : ledger.unbalancedTransactions()) {
            mismatches++;
            insertItem(runId, null, new Reconciler.Finding("LEDGER_IMBALANCE", null, null, null, "Ledger transaction " + tx + " does not balance"));
        }
        jdbc.sql("""
                UPDATE reconciliation.recon_run SET status = 'COMPLETED', payment_count = :n, mismatch_count = :m, finished_at = now()
                WHERE id = :id
                """).param("n", dayPayments.size()).param("m", mismatches).param("id", runId).update();
        log.info("Reconciliation for {}: {} payments, {} mismatches", day, dayPayments.size(), mismatches);
        return new Done();
    }

    Item resolveItem(UUID itemId, String status, String note, String actorId, String role, String ip) {
        if (!status.equals("RESOLVED") && !status.equals("ESCALATED")) {
            throw ApiException.invalidField("status", "Use RESOLVED or ESCALATED.");
        }
        if (note == null || note.isBlank()) {
            throw ApiException.invalidField("note", "Say what was done.");
        }
        Item before = item(itemId);
        if (!before.status().equals("OPEN") && !before.status().equals("ESCALATED")) {
            throw new ApiException(ErrorCode.STATE_CONFLICT, "This item does not need action.");
        }
        transaction.executeWithoutResult(s -> {
            jdbc.sql("UPDATE reconciliation.recon_item SET status = :s, resolution = :n, resolved_by = :by WHERE id = :id")
                    .param("s", status).param("n", note).param("by", actorId).param("id", itemId).update();
            audit.record(new Audit.Actor(actorId, role, ip), "RECONCILIATION_ITEM_" + status, "RECON_ITEM", itemId.toString(),
                    Map.of("before", before.status(), "after", status, "note", note, "result", before.result()));
        });
        return item(itemId);
    }

    List<Run> runs() {
        return jdbc.sql("SELECT * FROM reconciliation.recon_run ORDER BY run_date DESC LIMIT 90").query(ReconciliationService::run).list();
    }

    Run runForDate(LocalDate day) {
        return jdbc.sql("SELECT * FROM reconciliation.recon_run WHERE run_date = :d").param("d", day).query(ReconciliationService::run).single();
    }

    List<Item> items(UUID runId, String result) {
        return jdbc.sql("""
                SELECT * FROM reconciliation.recon_item WHERE run_id = :run AND (CAST(:result AS text) IS NULL OR result = :result)
                ORDER BY (result = 'MATCHED'), created_at
                """).param("run", runId).param("result", result).query(ReconciliationService::item).list();
    }

    List<Item> openItems() {
        return jdbc.sql("SELECT * FROM reconciliation.recon_item WHERE status IN ('OPEN', 'ESCALATED') ORDER BY created_at LIMIT 200")
                .query(ReconciliationService::item).list();
    }

    private Item item(UUID id) {
        return jdbc.sql("SELECT * FROM reconciliation.recon_item WHERE id = :id").param("id", id).query(ReconciliationService::item)
                .optional().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such reconciliation item."));
    }

    private void insertItem(UUID runId, UUID paymentId, Reconciler.Finding f) {
        jdbc.sql("""
                INSERT INTO reconciliation.recon_item (id, run_id, payment_id, result, gateway_amount, ledger_amount, biller_amount, detail, status)
                VALUES (:id, :run, :payment, :result, :g, :l, :b, :detail, :status)
                ON CONFLICT (run_id, payment_id) DO NOTHING
                """).param("id", Ids.newId()).param("run", runId).param("payment", paymentId).param("result", f.result())
                .param("g", f.gatewayAmount()).param("l", f.ledgerAmount()).param("b", f.billerAmount()).param("detail", f.detail())
                .param("status", f.result().equals("MATCHED") ? "MATCHED" : "OPEN").update();
    }

    private static Run run(ResultSet rs, int n) throws SQLException {
        OffsetDateTime finished = rs.getObject("finished_at", OffsetDateTime.class);
        return new Run(rs.getObject("id", UUID.class), rs.getObject("run_date", LocalDate.class), rs.getString("status"),
                rs.getInt("payment_count"), rs.getInt("mismatch_count"), rs.getString("triggered_by"),
                rs.getObject("started_at", OffsetDateTime.class).toInstant(), finished == null ? null : finished.toInstant());
    }

    private static Item item(ResultSet rs, int n) throws SQLException {
        return new Item(rs.getObject("id", UUID.class), rs.getObject("run_id", UUID.class), rs.getObject("payment_id", UUID.class),
                rs.getString("result"), rs.getBigDecimal("gateway_amount"), rs.getBigDecimal("ledger_amount"),
                rs.getBigDecimal("biller_amount"), rs.getString("detail"), rs.getString("status"), rs.getString("resolution"),
                rs.getString("resolved_by"));
    }
}
