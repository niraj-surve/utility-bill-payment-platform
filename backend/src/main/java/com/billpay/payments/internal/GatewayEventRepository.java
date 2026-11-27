package com.billpay.payments.internal;

import com.billpay.shared.Ids;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Hand-written SQL for payments.gateway_event: every webhook as received, deduplicated by event id. */
@Repository
class GatewayEventRepository {

    record GatewayEvent(UUID id, String eventId, String type, String payload) {
    }

    private final JdbcClient jdbc;

    GatewayEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Stores the event; returns its row id, or empty when this event id was stored before. */
    Optional<UUID> insertIfNew(String eventId, String type, String orderId, String payload) {
        UUID id = Ids.newId();
        int inserted = jdbc.sql("""
                INSERT INTO payments.gateway_event (id, event_id, type, order_id, payload)
                VALUES (:id, :eventId, :type, :orderId, CAST(:payload AS jsonb))
                ON CONFLICT (event_id) DO NOTHING
                """)
                .param("id", id).param("eventId", eventId).param("type", type)
                .param("orderId", orderId).param("payload", payload)
                .update();
        return inserted == 1 ? Optional.of(id) : Optional.empty();
    }

    /** Claims an unprocessed event for processing; SKIP LOCKED lets two workers never take the same one. */
    Optional<GatewayEvent> lockUnprocessed(UUID id) {
        return jdbc.sql("""
                SELECT id, event_id, type, payload::text AS payload FROM payments.gateway_event
                WHERE id = :id AND processed_at IS NULL FOR UPDATE SKIP LOCKED
                """)
                .param("id", id)
                .query((rs, n) -> new GatewayEvent(rs.getObject("id", UUID.class), rs.getString("event_id"),
                        rs.getString("type"), rs.getString("payload")))
                .optional();
    }

    void markProcessed(UUID id, String outcome, Instant at) {
        jdbc.sql("UPDATE payments.gateway_event SET processed_at = :at, outcome = :outcome WHERE id = :id")
                .param("id", id).param("outcome", outcome).param("at", PaymentRepository.utc(at)).update();
    }

    /** Events stored but not processed for a while: the app may have stopped mid-way. */
    List<UUID> unprocessedBefore(Instant before) {
        return jdbc.sql("SELECT id FROM payments.gateway_event WHERE processed_at IS NULL AND received_at < :before ORDER BY received_at LIMIT 100")
                .param("before", PaymentRepository.utc(before))
                .query(UUID.class).list();
    }
}
