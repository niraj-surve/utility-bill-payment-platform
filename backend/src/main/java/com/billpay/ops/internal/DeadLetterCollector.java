package com.billpay.ops.internal;

import com.billpay.shared.Ids;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Keeps every dead-lettered Kafka record (failed 3 attempts) so operators can see and act on it. */
@Component
class DeadLetterCollector {

    private final JdbcClient jdbc;

    DeadLetterCollector(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @KafkaListener(topics = {"payment.events.dlt", "billing.events.dlt", "dispute.events.dlt"}, groupId = "ops-dead-letters")
    public void collect(ConsumerRecord<String, String> record) {
        Header error = record.headers().lastHeader("kafka_dlt-exception-message");
        jdbc.sql("INSERT INTO ops.dead_letter (id, topic, record_key, value, error) VALUES (:id, :topic, :key, :value, :error)")
                .param("id", Ids.newId()).param("topic", record.topic()).param("key", record.key()).param("value", record.value())
                .param("error", error == null ? null : new String(error.value(), StandardCharsets.UTF_8))
                .update();
    }
}
