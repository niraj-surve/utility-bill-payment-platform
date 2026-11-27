package com.billpay.scheduler.internal;

import com.billpay.scheduler.Jobs;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Scheduling only. Kept apart from {@link JobRunner} on purpose: handlers schedule jobs too, and
 * the runner needs all handlers, so one class doing both would depend on itself.
 */
@Service
class JdbcJobs implements Jobs {

    private final JobRepository jobs;
    private final Clock clock;

    JdbcJobs(JobRepository jobs, Clock clock) {
        this.jobs = jobs;
        this.clock = clock;
    }

    @Override
    public boolean schedule(String type, String dedupeKey, Map<String, String> payload, Instant runAt, int maxAttempts) {
        return jobs.insert(type, dedupeKey, payload, runAt, maxAttempts);
    }

    @Override
    public boolean runNow(String dedupeKey) {
        return jobs.runNow(dedupeKey, clock.instant());
    }
}
