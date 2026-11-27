package com.billpay.ops.internal;

import com.billpay.payments.PaymentQueries;
import com.billpay.payments.PaymentState;
import com.billpay.scheduler.JobQueries;
import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The work queue, dashboard counts, background jobs and Kafka dead letters. */
@RestController
@RequestMapping("/api/v1/ops")
@PreAuthorize("hasAnyRole('OPERATOR', 'SUPERVISOR')")
class OpsQueueController {

    record Summary(Map<PaymentState, Long> paymentsByState, double successRateLast24h, int queueDepth,
            int refundsAwaitingApproval, int deadJobs) {
    }

    record DeadLetter(UUID id, String topic, String recordKey, String value, String error, Instant receivedAt) {
    }

    private final PaymentQueries payments;
    private final JobQueries jobs;
    private final ObjectProvider<QueueSection> sections;
    private final JdbcClient jdbc;

    OpsQueueController(PaymentQueries payments, JobQueries jobs, ObjectProvider<QueueSection> sections, JdbcClient jdbc) {
        this.payments = payments;
        this.jobs = jobs;
        this.sections = sections;
        this.jdbc = jdbc;
    }

    /** Payments in MANUAL_REVIEW or stuck, refunds awaiting approval, plus open disputes and reconciliation exceptions. */
    @GetMapping("/queue")
    Map<String, Object> queue() {
        java.util.LinkedHashMap<String, Object> queue = new java.util.LinkedHashMap<>();
        queue.put("payments", payments.needingAttention());
        queue.put("refunds_awaiting_approval", payments.refundsAwaitingApproval());
        sections.orderedStream().forEach(section -> queue.put(section.name(), section.items()));
        return queue;
    }

    @GetMapping("/metrics/summary")
    Summary summary() {
        return new Summary(payments.countsByState(), payments.successRateLast24h(), payments.needingAttention().size(),
                payments.refundsAwaitingApproval().size(), jobs.list("DEAD", null, 500).size());
    }

    @GetMapping("/jobs")
    Map<String, List<JobQueries.JobView>> jobs(@RequestParam(defaultValue = "DEAD") String status,
            @RequestParam(required = false) @Nullable String type, @RequestParam(defaultValue = "100") int limit) {
        return Map.of("items", jobs.list(status, type, limit));
    }

    @PostMapping("/jobs/{id}/retry")
    ResponseEntity<Void> retry(@PathVariable UUID id) {
        if (!jobs.retryDead(id)) {
            throw new ApiException(ErrorCode.STATE_CONFLICT, "Only dead jobs can be retried.");
        }
        return ResponseEntity.accepted().build();
    }

    @GetMapping("/dead-letters")
    Map<String, List<DeadLetter>> deadLetters(@RequestParam(required = false) @Nullable String topic,
            @RequestParam(defaultValue = "100") int limit) {
        return Map.of("items", jdbc.sql("""
                SELECT id, topic, record_key, value, error, received_at FROM ops.dead_letter
                WHERE (CAST(:topic AS text) IS NULL OR topic = :topic) ORDER BY received_at DESC LIMIT :limit
                """)
                .param("topic", topic).param("limit", Math.clamp(limit, 1, 500))
                .query((rs, n) -> new DeadLetter(rs.getObject("id", UUID.class), rs.getString("topic"), rs.getString("record_key"),
                        rs.getString("value"), rs.getString("error"), rs.getObject("received_at", OffsetDateTime.class).toInstant()))
                .list());
    }
}
