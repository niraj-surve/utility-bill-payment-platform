package com.billpay.payments.internal;

import com.billpay.payments.PaymentState;
import com.billpay.payments.PaymentStateChanged;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves payments between states. Every move runs in one database transaction that:
 * <ol>
 *   <li>checks the move is one of the 13 legal transitions,</li>
 *   <li>updates the payment only if its version is unchanged (optimistic locking),</li>
 *   <li>writes the payment_state_history row,</li>
 *   <li>publishes {@link PaymentStateChanged}, which listeners act on only after the commit.</li>
 * </ol>
 * Either all of it happens or none of it. Moves only go forward: a late or repeated event that
 * would move a payment backwards (for example a webhook arriving after the biller confirmed) is
 * logged and ignored, never applied.
 */
@Component
class PaymentStateMachine {

    private static final Logger log = LoggerFactory.getLogger(PaymentStateMachine.class);

    /** What happened when a move was asked for. */
    enum Outcome { MOVED, ALREADY_THERE, NOT_ALLOWED }

    private final PaymentRepository payments;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    PaymentStateMachine(PaymentRepository payments, TransactionTemplate transaction,
            ApplicationEventPublisher events, Clock clock) {
        this.payments = payments;
        this.transaction = transaction;
        this.events = events;
        this.clock = clock;
    }

    /** Applies a move from {@code from} to {@code to}, retrying once if another process changed the payment. */
    Outcome move(UUID paymentId, PaymentState from, PaymentState to, String reason, String actor) {
        for (int attempt = 0; attempt < 3; attempt++) {
            Outcome outcome = transaction.execute(status -> tryMove(paymentId, from, to, reason, actor));
            if (outcome != null) {
                return outcome;
            }
            // null: the version changed under us; read again and decide again.
        }
        throw new IllegalStateException("Payment " + paymentId + " kept changing; gave up moving it to " + to);
    }

    private Outcome tryMove(UUID paymentId, PaymentState from, PaymentState to, String reason, String actor) {
        PaymentRepository.Payment payment = payments.findById(paymentId)
                .orElseThrow(() -> new IllegalArgumentException("No payment " + paymentId));
        if (payment.state() == to) {
            return Outcome.ALREADY_THERE;   // a repeat of something already done: harmless
        }
        if (payment.state() != from || Transition.between(from, to).isEmpty()) {
            log.info("Ignored move of payment {} {} -> {}: it is {}", paymentId, from, to, payment.state());
            return Outcome.NOT_ALLOWED;
        }
        Instant now = clock.instant();
        if (!payments.updateState(paymentId, payment.version(), from, to, now)) {
            return null;   // someone else moved it between our read and our write
        }
        payments.insertHistory(paymentId, from, to, reason, actor, now);
        events.publishEvent(new PaymentStateChanged(paymentId, from, to, reason, actor, now));
        return Outcome.MOVED;
    }

    /** Is this move one of the 13 legal ones? */
    static boolean isLegal(PaymentState from, PaymentState to) {
        return Transition.between(from, to).isPresent();
    }
}
