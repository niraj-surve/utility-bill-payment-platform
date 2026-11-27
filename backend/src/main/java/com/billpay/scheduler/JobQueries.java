package com.billpay.scheduler;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The job table as operators see it: pending, running and dead jobs, and a retry for dead ones. */
public interface JobQueries {

    record JobView(UUID id, String type, String dedupeKey, String status, int attempts, int maxAttempts,
            Instant runAt, String lastError, Instant updatedAt) {
    }

    List<JobView> list(String status, String type, int limit);

    /** Back to PENDING with a fresh attempt budget; false if the job is not dead. */
    boolean retryDead(UUID jobId);
}
