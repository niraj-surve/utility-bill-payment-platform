package com.billpay.audit.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** GET /ops/audit: the audit trail, searchable by actor, entity and time (FR-OP-8). Supervisors only. */
@RestController
@PreAuthorize("hasRole('SUPERVISOR')")
class AuditController {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    record AuditEntry(long id, String actorId, String actorRole, String action, String entityType, String entityId,
            String detail, Instant at) {
    }

    record AuditPage(List<AuditEntry> items) {
    }

    private final JdbcClient jdbc;

    AuditController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/ops/audit")
    AuditPage search(@RequestParam(required = false) @Nullable String actor,
            @RequestParam(name = "entity_type", required = false) @Nullable String entityType,
            @RequestParam(name = "entity_id", required = false) @Nullable String entityId,
            @RequestParam(required = false) @Nullable LocalDate from, @RequestParam(required = false) @Nullable LocalDate to,
            @RequestParam(defaultValue = "100") int limit) {
        return new AuditPage(jdbc.sql("""
                SELECT id, actor_id, actor_role, action, entity_type, entity_id, detail::text AS detail, created_at
                FROM audit.audit_event
                WHERE (CAST(:actor AS text) IS NULL OR actor_id = :actor)
                  AND (CAST(:type AS text) IS NULL OR entity_type = :type)
                  AND (CAST(:id AS text) IS NULL OR entity_id = :id)
                  AND (CAST(:from AS timestamptz) IS NULL OR created_at >= :from)
                  AND (CAST(:to AS timestamptz) IS NULL OR created_at < :to)
                ORDER BY id DESC LIMIT :limit
                """)
                .param("actor", actor).param("type", entityType).param("id", entityId)
                .param("from", from == null ? null : from.atStartOfDay(INDIA).toOffsetDateTime())
                .param("to", to == null ? null : to.plusDays(1).atStartOfDay(INDIA).toOffsetDateTime())
                .param("limit", Math.clamp(limit, 1, 500))
                .query((rs, n) -> new AuditEntry(rs.getLong("id"), rs.getString("actor_id"), rs.getString("actor_role"),
                        rs.getString("action"), rs.getString("entity_type"), rs.getString("entity_id"), rs.getString("detail"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list());
    }
}
