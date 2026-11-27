package com.billpay.payments.internal;

import com.billpay.payments.PaymentState;
import java.util.UUID;
import org.springframework.context.ApplicationContext;

/** Lets tests outside this package drive the state machine directly, without making it public. */
public final class TestAccess {

    public interface Machine {
        void move(UUID paymentId, PaymentState from, PaymentState to, String reason, String actor);
    }

    private TestAccess() {
    }

    public static Machine machine(ApplicationContext context) {
        PaymentStateMachine machine = context.getBean(PaymentStateMachine.class);
        return (id, from, to, reason, actor) -> machine.move(id, from, to, reason, actor);
    }
}
