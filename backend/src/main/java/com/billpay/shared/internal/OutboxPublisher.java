package com.billpay.shared.internal;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends outbox rows to Kafka (Architecture: Outbox and Kafka). One publisher at a time across all
 * instances, guarded by a PostgreSQL advisory lock; rows go out in id order, so one payment's events
 * stay in order; a row is marked published only after Kafka acknowledged it (acks=all). If Kafka is
 * down nothing is marked, and the same rows are sent again later: consumers de-duplicate.
 */
@Component
class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    /** Any fixed number shared by all instances; it names the "outbox publisher" lock. */
    private static final long LOCK_KEY = 7_316_001L;

    private record Row(long id, String topic, String key, String value) {
    }

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final boolean enabled;

    OutboxPublisher(JdbcClient jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate transaction,
            @Value("${billpay.outbox.enabled:true}") boolean enabled) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.transaction = transaction;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${billpay.outbox.poll-interval:PT0.5S}")
    void publish() {
        if (!enabled) {
            return;
        }
        try {
            transaction.executeWithoutResult(status -> {
                // Released automatically at the end of this transaction.
                if (!jdbc.sql("SELECT pg_try_advisory_xact_lock(:key)").param("key", LOCK_KEY).query(Boolean.class).single()) {
                    return;   // another instance is publishing
                }
                List<Row> rows = jdbc.sql("""
                        SELECT id, topic, aggregate_id::text AS key, payload::text AS value FROM public.outbox
                        WHERE published_at IS NULL ORDER BY id LIMIT 100
                        """)
                        .query((rs, n) -> new Row(rs.getLong("id"), rs.getString("topic"), rs.getString("key"), rs.getString("value")))
                        .list();
                for (Row row : rows) {
                    send(row);
                    jdbc.sql("UPDATE public.outbox SET published_at = :now WHERE id = :id")
                            .param("now", OffsetDateTime.now()).param("id", row.id()).update();
                }
            });
        } catch (RuntimeException e) {
            log.warn("Outbox publishing paused, will retry: {}", e.getMessage());
        }
    }

    private void send(Row row) {
        try {
            kafka.send(row.topic(), row.key(), row.value()).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (Exception e) {
            throw new IllegalStateException("Kafka did not acknowledge outbox row " + row.id(), e);
        }
    }

    /** Retention: published rows older than 30 days are removed nightly (Database Design: Retention). */
    @Scheduled(cron = "0 15 3 * * *", zone = "Asia/Kolkata")
    void cleanUp() {
        int deleted = jdbc.sql("DELETE FROM public.outbox WHERE published_at < now() - interval '30 days'").update();
        int processed = jdbc.sql("DELETE FROM public.processed_event WHERE processed_at < now() - interval '30 days'").update();
        log.info("Outbox retention: removed {} published events and {} processed-event markers", deleted, processed);
    }
}
