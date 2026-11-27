package com.billpay.payments.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.billpay.payments.PaymentState;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Architecture: "A unit test tries all 81 state pairs and asserts that exactly these 13 succeed." */
class TransitionTests {

    static final Set<String> LEGAL = Set.of(
            "INITIATED->GATEWAY_PAID", "INITIATED->FAILED",
            "GATEWAY_PAID->BILLER_CONFIRMED", "BILLER_CONFIRMED->COMPLETED",
            "GATEWAY_PAID->BILLER_UNKNOWN", "BILLER_UNKNOWN->BILLER_CONFIRMED",
            "GATEWAY_PAID->REFUND_PENDING", "BILLER_UNKNOWN->REFUND_PENDING",
            "BILLER_UNKNOWN->MANUAL_REVIEW", "REFUND_PENDING->REFUNDED",
            "REFUND_PENDING->MANUAL_REVIEW", "MANUAL_REVIEW->BILLER_CONFIRMED",
            "MANUAL_REVIEW->REFUND_PENDING");

    @Test
    void exactlyThirteenOfTheEightyOnePairsAreLegal() {
        Set<String> allowed = new HashSet<>();
        int pairs = 0;
        for (PaymentState from : PaymentState.values()) {
            for (PaymentState to : PaymentState.values()) {
                pairs++;
                if (PaymentStateMachine.isLegal(from, to)) {
                    allowed.add(from + "->" + to);
                }
            }
        }
        assertThat(pairs).isEqualTo(81);
        assertThat(allowed).isEqualTo(LEGAL);
    }

    @Test
    void nothingLeavesATerminalState() {
        for (PaymentState from : PaymentState.values()) {
            if (from.isTerminal()) {
                for (PaymentState to : PaymentState.values()) {
                    assertThat(PaymentStateMachine.isLegal(from, to)).as(from + " -> " + to).isFalse();
                }
            }
        }
    }

    @Test
    void customersNeverSeeStateNames() {
        for (PaymentState state : PaymentState.values()) {
            assertThat(state.displayStatus()).doesNotContain("_").isNotBlank();
        }
    }
}
