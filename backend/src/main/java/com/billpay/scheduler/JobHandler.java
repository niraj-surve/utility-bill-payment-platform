package com.billpay.scheduler;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Does one type of job. Handlers must be safe to run more than once for the same job (a worker can
 * crash after doing the work but before recording it), which the dedupe keys and the payment
 * state machine make easy: a second run finds the work already done.
 */
public interface JobHandler {

    String type();

    Result handle(Job job);

    /** The job as the handler sees it. */
    record Job(UUID id, String type, String dedupeKey, Map<String, String> payload, int attempt, int maxAttempts) {

        public boolean isLastAttempt() {
            return attempt >= maxAttempts;
        }
    }

    /** What the handler decided. Throwing an exception counts as {@link RetryLater} with backoff. */
    sealed interface Result {
    }

    record Done() implements Result {
    }

    record RetryAt(Instant when, String reason) implements Result {
    }

    record RetryLater(String reason) implements Result {
    }

    /** Give up now; operators see the job on the dead-letter list. */
    record Dead(String reason) implements Result {
    }
}
