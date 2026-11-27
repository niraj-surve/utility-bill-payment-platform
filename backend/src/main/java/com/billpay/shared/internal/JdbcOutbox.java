package com.billpay.shared.internal;

import com.billpay.shared.EventEnvelope;
import com.billpay.shared.Ids;
import com.billpay.shared.Outbox;
import com.billpay.shared.ProcessedEvents;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class JdbcOutbox implements Outbox, ProcessedEvents {

    private final JdbcClient jdbc;
    private final Clock clock;

    JdbcOutbox(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String topic, UUID aggregateId, String eventType, Map<String, Object> payload) {
        Instant now = clock.instant();
        EventEnvelope envelope = new EventEnvelope(Ids.newId(), now, eventType, 1, aggregateId, payload);
        jdbc.sql("""
                INSERT INTO public.outbox (event_id, aggregate_id, topic, event_type, payload, occurred_at)
                VALUES (:eventId, :aggregateId, :topic, :type, CAST(:payload AS jsonb), :at)
                """)
                .param("eventId", envelope.eventId()).param("aggregateId", aggregateId).param("topic", topic)
                .param("type", eventType).param("payload", envelope.toJson()).param("at", now.atOffset(ZoneOffset.UTC))
                .update();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstTime(String consumer, UUID eventId) {
        return jdbc.sql("INSERT INTO public.processed_event (consumer, event_id) VALUES (:c, :e) ON CONFLICT DO NOTHING")
                .param("c", consumer).param("e", eventId).update() == 1;
    }
}
