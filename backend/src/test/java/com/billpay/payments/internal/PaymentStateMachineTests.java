package com.billpay.payments.internal;

import static com.billpay.payments.PaymentState.BILLER_CONFIRMED;
import static com.billpay.payments.PaymentState.FAILED;
import static com.billpay.payments.PaymentState.GATEWAY_PAID;
import static com.billpay.payments.PaymentState.INITIATED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.billpay.TestcontainersConfiguration;
import com.billpay.payments.PaymentState;
import com.billpay.shared.Ids;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;

/** The state machine against a real PostgreSQL: history, forward-only, races and one live payment per bill. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class PaymentStateMachineTests {

    @Autowired
    PaymentStateMachine machine;

    @Autowired
    PaymentRepository payments;

    @Test
    void aLegalMoveUpdatesTheStateAndWritesHistory() {
        UUID id = newPayment(UUID.randomUUID());

        assertThat(machine.move(id, INITIATED, GATEWAY_PAID, "order.paid webhook", "WEBHOOK"))
                .isEqualTo(PaymentStateMachine.Outcome.MOVED);

        PaymentRepository.Payment payment = payments.findById(id).orElseThrow();
        assertThat(payment.state()).isEqualTo(GATEWAY_PAID);
        assertThat(payment.version()).isEqualTo(1);
        assertThat(payments.history(id)).extracting(PaymentRepository.HistoryEntry::toState)
                .containsExactly(INITIATED, GATEWAY_PAID);
    }

    @Test
    void anIllegalMoveChangesNothing() {
        UUID id = newPayment(UUID.randomUUID());

        assertThat(machine.move(id, INITIATED, BILLER_CONFIRMED, "skipping ahead", "TEST"))
                .isEqualTo(PaymentStateMachine.Outcome.NOT_ALLOWED);
        assertThat(payments.findById(id).orElseThrow().state()).isEqualTo(INITIATED);
    }

    @Test
    void aLateEventNeverMovesAPaymentBackwards() {
        UUID id = newPayment(UUID.randomUUID());
        machine.move(id, INITIATED, GATEWAY_PAID, "paid", "WEBHOOK");

        // A payment.failed webhook that arrives late, after the payment was captured: ignored.
        assertThat(machine.move(id, INITIATED, FAILED, "late payment.failed", "WEBHOOK"))
                .isEqualTo(PaymentStateMachine.Outcome.NOT_ALLOWED);
        assertThat(payments.findById(id).orElseThrow().state()).isEqualTo(GATEWAY_PAID);
    }

    @Test
    void aRepeatedEventIsHarmless() {
        UUID id = newPayment(UUID.randomUUID());
        machine.move(id, INITIATED, GATEWAY_PAID, "paid", "WEBHOOK");

        assertThat(machine.move(id, INITIATED, GATEWAY_PAID, "paid again", "WEBHOOK"))
                .isEqualTo(PaymentStateMachine.Outcome.ALREADY_THERE);
        assertThat(payments.history(id)).hasSize(2);
    }

    @Test
    void whenTwoProcessesRaceExactlyOneMoveWins() throws Exception {
        UUID id = newPayment(UUID.randomUUID());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Callable<PaymentStateMachine.Outcome> paid = () -> machine.move(id, INITIATED, GATEWAY_PAID, "paid", "A");
        Callable<PaymentStateMachine.Outcome> failed = () -> machine.move(id, INITIATED, FAILED, "failed", "B");

        Future<PaymentStateMachine.Outcome> a = pool.submit(paid);
        Future<PaymentStateMachine.Outcome> b = pool.submit(failed);
        pool.shutdown();

        assertThat(java.util.List.of(a.get(), b.get())).containsOnlyOnce(PaymentStateMachine.Outcome.MOVED);
        assertThat(payments.history(id)).hasSize(2);   // created + exactly one move
    }

    @Test
    void theDatabaseRefusesASecondLivePaymentForTheSameBill() {
        UUID bill = UUID.randomUUID();
        newPayment(bill);

        assertThatThrownBy(() -> newPayment(bill)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void aBillCanBePaidAgainAfterAFailedPayment() {
        UUID bill = UUID.randomUUID();
        UUID first = newPayment(bill);
        machine.move(first, INITIATED, FAILED, "checkout failed", "WEBHOOK");

        assertThat(newPayment(bill)).isNotNull();
    }

    private UUID newPayment(UUID billId) {
        UUID id = Ids.newId();
        Instant now = Instant.now();
        payments.insert(new PaymentRepository.Payment(id, UUID.randomUUID(), billId, UUID.randomUUID(),
                new BigDecimal("1845.00"), new BigDecimal("18.45"), PaymentState.INITIATED,
                "key-" + id, "hash", now, 0, now));
        payments.insertHistory(id, null, PaymentState.INITIATED, "created", "TEST", now);
        return id;
    }
}
