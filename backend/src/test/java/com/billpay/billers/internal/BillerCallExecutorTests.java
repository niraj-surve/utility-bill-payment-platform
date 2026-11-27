package com.billpay.billers.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.billpay.billers.BillFetchResult;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** The three guards around biller calls, with small numbers so the tests run fast. */
class BillerCallExecutorTests {

    // Time limit 300 ms; breaker opens at 50% failures over the last 4 calls; stays open 500 ms.
    final BillerCallExecutor executor = new BillerCallExecutor(new BillerConnectionProperties.Resilience(
            Duration.ofMillis(300), 50, 4, 4, Duration.ofMillis(500), 2));

    final AtomicInteger callsReachingBiller = new AtomicInteger();

    @Test
    void aDefiniteAnswerPassesThrough() {
        assertThat(executor.fetch("A", counted(BillFetchResult.ConsumerNotFound::new)))
                .isInstanceOf(BillFetchResult.ConsumerNotFound.class);
    }

    @Test
    void repeatedFailuresOpenTheCircuitSoTheBillerIsLeftAlone() {
        for (int i = 0; i < 4; i++) {
            assertThat(executor.fetch("A", failing())).isEqualTo(new BillFetchResult.Unavailable("ERROR"));
        }
        assertThat(executor.breakerState("A")).isEqualTo("OPEN");

        BillFetchResult next = executor.fetch("A", counted(BillFetchResult.ConsumerNotFound::new));

        assertThat(next).isEqualTo(new BillFetchResult.Unavailable("CIRCUIT_OPEN"));
        assertThat(callsReachingBiller).hasValue(4);   // the fifth call never reached the biller
    }

    @Test
    void oneBillersOutageDoesNotAffectAnother() {
        for (int i = 0; i < 4; i++) {
            executor.fetch("A", failing());
        }

        assertThat(executor.fetch("B", counted(BillFetchResult.ConsumerNotFound::new)))
                .isInstanceOf(BillFetchResult.ConsumerNotFound.class);
        assertThat(executor.breakerState("B")).isEqualTo("CLOSED");
    }

    @Test
    void theCircuitClosesAgainOnceTheBillerRecovers() throws InterruptedException {
        for (int i = 0; i < 4; i++) {
            executor.fetch("A", failing());
        }
        Thread.sleep(600);   // past the 500 ms open period: the breaker lets test calls through

        executor.fetch("A", counted(BillFetchResult.ConsumerNotFound::new));
        executor.fetch("A", counted(BillFetchResult.ConsumerNotFound::new));

        assertThat(executor.breakerState("A")).isEqualTo("CLOSED");
    }

    @Test
    void aSlowBillerIsAbandonedAtTheTimeLimit() {
        long start = System.nanoTime();

        BillFetchResult result = executor.fetch("A", () -> {
            sleep(2_000);
            return new BillFetchResult.ConsumerNotFound();
        });

        assertThat(result).isEqualTo(new BillFetchResult.Unavailable("TIMEOUT"));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
    }

    private Supplier<BillFetchResult> counted(Supplier<BillFetchResult> answer) {
        return () -> {
            callsReachingBiller.incrementAndGet();
            return answer.get();
        };
    }

    private Supplier<BillFetchResult> failing() {
        return () -> {
            callsReachingBiller.incrementAndGet();
            throw new BillerCallException("503");
        };
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
