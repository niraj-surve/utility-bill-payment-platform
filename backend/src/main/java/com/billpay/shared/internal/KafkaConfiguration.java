package com.billpay.shared.internal;

import com.billpay.shared.Outbox;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Topics and consumer error handling (ADR-007). Topics are created here because the broker does
 * not create them on demand. A record that fails 3 times goes to "&lt;topic&gt;.dlt", which
 * operators can list, instead of blocking the partition behind it.
 */
@Configuration(proxyBeanMethods = false)
class KafkaConfiguration {

    @Bean
    KafkaAdmin.NewTopics billpayTopics() {
        return new KafkaAdmin.NewTopics(
                TopicBuilder.name(Outbox.PAYMENT_EVENTS).partitions(3).replicas(1).build(),
                TopicBuilder.name(Outbox.PAYMENT_EVENTS + ".dlt").partitions(3).replicas(1).build(),
                TopicBuilder.name(Outbox.BILLING_EVENTS).partitions(3).replicas(1).build(),
                TopicBuilder.name(Outbox.BILLING_EVENTS + ".dlt").partitions(3).replicas(1).build(),
                TopicBuilder.name(Outbox.DISPUTE_EVENTS).partitions(3).replicas(1).build(),
                TopicBuilder.name(Outbox.DISPUTE_EVENTS + ".dlt").partitions(3).replicas(1).build());
    }

    /** 1 attempt + 2 retries a second apart, then the dead-letter topic (same partition). */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> template) {
        return new DefaultErrorHandler(new DeadLetterPublishingRecoverer(template), new FixedBackOff(1000L, 2L));
    }
}
