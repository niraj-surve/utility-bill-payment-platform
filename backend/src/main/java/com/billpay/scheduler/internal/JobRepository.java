package com.billpay.scheduler.internal;

import com.billpay.shared.Ids;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Hand-written SQL for scheduler.job. */
@Repository
class JobRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    record ClaimedJob(UUID id, String type, String dedupeKey, Map<String, String> payload, int attempts, int maxAttempts) {
    }

    record JobRow(UUID id, String type, String dedupeKey, String status, int attempts, int maxAttempts,
            Instant runAt, String lastError, Instant updatedAt) {
    }

    private final JdbcClient jdbc;

    JobRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    boolean insert(String type, String dedupeKey, Map<String, String> payload, Instant runAt, int maxAttempts) {
        return jdbc.sql("""
                INSERT INTO scheduler.job (id, type, dedupe_key, payload, run_at, max_attempts)
                VALUES (:id, :type, :key, CAST(:payload AS jsonb), :runAt, :max)
                ON CONFLICT (dedupe_key) DO NOTHING
                """)
                .param("id", Ids.newId()).param("type", type).param("key", dedupeKey)
                .param("payload", JSON.writeValueAsString(payload)).param("runAt", utc(runAt)).param("max", maxAttempts)
                .update() == 1;
    }

    /**
     * Claims up to {@code limit} due jobs. FOR UPDATE SKIP LOCKED lets several workers claim at the
     * same time without ever taking the same job; the lease says how long this worker holds it.
     */
    List<ClaimedJob> claimDue(Instant now, Instant leaseUntil, int limit) {
        return jdbc.sql("""
                UPDATE scheduler.job SET status = 'RUNNING', attempts = attempts + 1, lease_until = :lease, updated_at = :now
                WHERE id IN (
                    SELECT id FROM scheduler.job
                    WHERE status = 'PENDING' AND run_at <= :now
                    ORDER BY run_at LIMIT :limit
                    FOR UPDATE SKIP LOCKED)
                RETURNING id, type, dedupe_key, payload::text AS payload, attempts, max_attempts
                """)
                .param("now", utc(now)).param("lease", utc(leaseUntil)).param("limit", limit)
                .query((rs, n) -> new ClaimedJob(rs.getObject("id", UUID.class), rs.getString("type"),
                        rs.getString("dedupe_key"), JSON.readValue(rs.getString("payload"), new TypeReference<Map<String, String>>() { }),
                        rs.getInt("attempts"), rs.getInt("max_attempts")))
                .list();
    }

    boolean runNow(String dedupeKey, Instant now) {
        return jdbc.sql("UPDATE scheduler.job SET run_at = :now, updated_at = :now WHERE dedupe_key = :k AND status = 'PENDING'")
                .param("k", dedupeKey).param("now", utc(now)).update() == 1;
    }

    void markDone(UUID id, Instant now) {
        jdbc.sql("UPDATE scheduler.job SET status = 'DONE', lease_until = NULL, updated_at = :now WHERE id = :id")
                .param("id", id).param("now", utc(now)).update();
    }

    void reschedule(UUID id, Instant runAt, String error, Instant now) {
        jdbc.sql("""
                UPDATE scheduler.job SET status = 'PENDING', run_at = :runAt, last_error = :error, lease_until = NULL,
                       updated_at = :now WHERE id = :id
                """)
                .param("id", id).param("runAt", utc(runAt)).param("error", truncate(error)).param("now", utc(now)).update();
    }

    void markDead(UUID id, String error, Instant now) {
        jdbc.sql("UPDATE scheduler.job SET status = 'DEAD', last_error = :error, lease_until = NULL, updated_at = :now WHERE id = :id")
                .param("id", id).param("error", truncate(error)).param("now", utc(now)).update();
    }

    /** Jobs whose worker vanished (crash, restart) go back to PENDING. */
    int releaseExpiredLeases(Instant now) {
        return jdbc.sql("""
                UPDATE scheduler.job SET status = 'PENDING', lease_until = NULL, updated_at = :now,
                       last_error = COALESCE(last_error, 'worker lease expired')
                WHERE status = 'RUNNING' AND lease_until < :now
                """)
                .param("now", utc(now)).update();
    }

    List<JobRow> findByStatus(String status, int limit) {
        return jdbc.sql("""
                SELECT id, type, dedupe_key, status, attempts, max_attempts, run_at, last_error, updated_at
                FROM scheduler.job WHERE status = :status ORDER BY updated_at DESC LIMIT :limit
                """)
                .param("status", status).param("limit", limit)
                .query((rs, n) -> new JobRow(rs.getObject("id", UUID.class), rs.getString("type"), rs.getString("dedupe_key"),
                        rs.getString("status"), rs.getInt("attempts"), rs.getInt("max_attempts"),
                        rs.getObject("run_at", OffsetDateTime.class).toInstant(), rs.getString("last_error"),
                        rs.getObject("updated_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /** An operator retries a dead job: back to PENDING with a fresh attempt budget. */
    boolean retryDead(UUID id, Instant now) {
        return jdbc.sql("""
                UPDATE scheduler.job SET status = 'PENDING', run_at = :now, attempts = 0, updated_at = :now
                WHERE id = :id AND status = 'DEAD'
                """)
                .param("id", id).param("now", utc(now)).update() == 1;
    }

    private static String truncate(String error) {
        return error == null ? null : error.length() > 1000 ? error.substring(0, 1000) : error;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
