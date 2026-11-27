package com.billpay.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.billpay.TestcontainersConfiguration;
import com.billpay.payments.PaymentState;
import com.billpay.payments.internal.TestAccess;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ConsumerFactory;

/** ADR-006: events written with the state change, published in order to Kafka, never rewritten. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OutboxTests {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationContext context;

    @Autowired
    ConsumerFactory<String, String> consumers;

    @Test
    void paymentEventsReachKafkaInOrderKeyedByPaymentId() {
        UUID payment = insertPayment();
        TestAccess.Machine machine = TestAccess.machine(context);
        machine.move(payment, PaymentState.INITIATED, PaymentState.GATEWAY_PAID, "paid", "TEST");
        machine.move(payment, PaymentState.GATEWAY_PAID, PaymentState.BILLER_UNKNOWN, "timeout", "TEST");

        await().atMost(Duration.ofSeconds(15)).until(() -> jdbc.sql(
                "SELECT count(*) FROM public.outbox WHERE aggregate_id = :p AND published_at IS NOT NULL")
                .param("p", payment).query(Long.class).single() == 2);

        List<EventEnvelope> received = new ArrayList<>();
        try (Consumer<String, String> consumer = consumers.createConsumer("outbox-test-" + UUID.randomUUID(), "test")) {
            consumer.subscribe(List.of(Outbox.PAYMENT_EVENTS));
            await().atMost(Duration.ofSeconds(15)).until(() -> {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (record.key().equals(payment.toString())) {
                        received.add(EventEnvelope.fromJson(record.value()));
                    }
                }
                return received.size() >= 2;
            });
        }

        assertThat(received).extracting(EventEnvelope::type).containsExactly("PaymentGatewayPaid", "PaymentBillerUnknown");
        assertThat(received.getFirst().aggregateId()).isEqualTo(payment);
        assertThat(received.getFirst().payload()).containsEntry("total", "1863.45").containsEntry("state", "GATEWAY_PAID");
    }

    @Test
    void anEventCanNeverBeRewritten() {
        UUID payment = insertPayment();
        TestAccess.machine(context).move(payment, PaymentState.INITIATED, PaymentState.FAILED, "declined", "TEST");

        assertThatThrownBy(() -> jdbc.sql("UPDATE public.outbox SET payload = '{}' WHERE aggregate_id = :p")
                .param("p", payment).update()).hasMessageContaining("insert-only");
    }

    private UUID insertPayment() {
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO payments.payment (id, user_id, bill_id, biller_id, amount, fee, state, idempotency_key,
                                              request_hash, state_entered_at)
                VALUES (:id, :u, :b, :biller, 1845.00, 18.45, 'INITIATED', :key, 'h', now())
                """).param("id", id).param("u", UUID.randomUUID()).param("b", UUID.randomUUID())
                .param("biller", UUID.randomUUID()).param("key", "k-" + id).update();
        return id;
    }

}
