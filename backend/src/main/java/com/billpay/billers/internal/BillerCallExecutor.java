package com.billpay.billers.internal;

import com.billpay.billers.BillFetchResult;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import java.net.ConnectException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Every biller call goes through here (ADR-013), wrapped in three guards, one set per biller:
 * <ol>
 *   <li><b>Bulkhead</b>: at most N calls in flight to one biller, so a slow biller cannot use up
 *       all our threads and drag the other billers down with it.</li>
 *   <li><b>Circuit breaker</b>: when half of the recent calls failed, it opens and answers
 *       "unavailable" at once without calling the biller; after a pause it lets a few test calls
 *       through and closes again if they work.</li>
 *   <li><b>Time limit</b>: a call that takes too long is abandoned and counted as a failure.</li>
 * </ol>
 * No other module imports Resilience4j; if we ever switch libraries, only this class changes.
 */
class BillerCallExecutor {

    private static final Logger log = LoggerFactory.getLogger(BillerCallExecutor.class);

    private final BillerConnectionProperties.Resilience settings;
    private final Map<String, Guards> guards = new ConcurrentHashMap<>();
    /** Each call runs on its own virtual thread, so the time limit can walk away from it. */
    private final ExecutorService calls = Executors.newVirtualThreadPerTaskExecutor();

    private record Guards(Bulkhead bulkhead, CircuitBreaker breaker, TimeLimiter timeLimiter) {
    }

    BillerCallExecutor(BillerConnectionProperties.Resilience settings) {
        this.settings = settings;
    }

    /** Why a guarded call produced no answer. */
    enum Failure {
        /** The breaker is open: the biller was not called at all. */
        CIRCUIT_OPEN,
        /** Too many calls in flight to this biller: not called. */
        BUSY,
        /** Known not processed: connection refused, or the biller said "busy, retry". */
        NOT_PROCESSED,
        /** No answer within the time limit: the biller may have acted. */
        TIMEOUT,
        /** Anything else (5xx, unreadable answer): the biller may have acted. */
        ERROR
    }

    /**
     * Runs one call to a biller inside its bulkhead, circuit breaker and time limit. When there is
     * no answer, {@code onFailure} turns the kind of failure into the caller's result type.
     */
    <T> T call(String billerCode, Supplier<T> call, Function<Failure, T> onFailure) {
        Guards g = guards.computeIfAbsent(billerCode, this::newGuards);
        Callable<T> timed = TimeLimiter.decorateFutureSupplier(g.timeLimiter(),
                () -> CompletableFuture.supplyAsync(call, calls));
        Callable<T> guarded = Bulkhead.decorateCallable(g.bulkhead(), CircuitBreaker.decorateCallable(g.breaker(), timed));
        try {
            return guarded.call();
        } catch (CallNotPermittedException open) {
            return onFailure.apply(Failure.CIRCUIT_OPEN);
        } catch (BulkheadFullException full) {
            return onFailure.apply(Failure.BUSY);
        } catch (TimeoutException slow) {
            log.warn("Biller {} did not answer within {}", billerCode, settings.timeLimit());
            return onFailure.apply(Failure.TIMEOUT);
        } catch (Exception failed) {
            boolean notProcessed = causedBy(failed, BillerNotProcessedException.class) || causedBy(failed, ConnectException.class);
            log.warn("Biller {} call failed ({}): {}", billerCode, notProcessed ? "not processed" : "outcome unknown", failed.getMessage());
            return onFailure.apply(notProcessed ? Failure.NOT_PROCESSED : Failure.ERROR);
        }
    }

    BillFetchResult fetch(String billerCode, Supplier<BillFetchResult> call) {
        return call(billerCode, call, failure -> new BillFetchResult.Unavailable(switch (failure) {
            case NOT_PROCESSED -> "ERROR";
            default -> failure.name();
        }));
    }

    private static boolean causedBy(Throwable error, Class<? extends Throwable> type) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }

    /** CLOSED (normal), OPEN (not calling) or HALF_OPEN (testing); for biller health (FR-BL-5). */
    String breakerState(String billerCode) {
        return guards.computeIfAbsent(billerCode, this::newGuards).breaker().getState().name();
    }

    private Guards newGuards(String billerCode) {
        CircuitBreaker breaker = CircuitBreaker.of(billerCode, CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(settings.windowSize())
                .minimumNumberOfCalls(settings.minimumCalls())
                .failureRateThreshold(settings.failureRatePercent())
                .waitDurationInOpenState(settings.openFor())
                .permittedNumberOfCallsInHalfOpenState(2)
                .build());
        breaker.getEventPublisher().onStateTransition(event ->
                log.warn("Circuit breaker for biller {}: {}", billerCode, event.getStateTransition()));

        Bulkhead bulkhead = Bulkhead.of(billerCode, BulkheadConfig.custom()
                .maxConcurrentCalls(settings.maxConcurrentCalls())
                .maxWaitDuration(Duration.ZERO)   // full means "busy" right away, never queue
                .build());
        TimeLimiter timeLimiter = TimeLimiter.of(TimeLimiterConfig.custom()
                .timeoutDuration(settings.timeLimit())
                .cancelRunningFuture(true)
                .build());
        return new Guards(bulkhead, breaker, timeLimiter);
    }
}
