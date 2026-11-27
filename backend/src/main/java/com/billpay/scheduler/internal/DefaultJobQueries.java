package com.billpay.scheduler.internal;

import com.billpay.scheduler.JobQueries;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class DefaultJobQueries implements JobQueries {

    private final JobRepository jobs;
    private final Clock clock;

    DefaultJobQueries(JobRepository jobs, Clock clock) {
        this.jobs = jobs;
        this.clock = clock;
    }

    @Override
    public List<JobView> list(String status, String type, int limit) {
        return jobs.findByStatus(status == null ? "DEAD" : status, Math.clamp(limit, 1, 500)).stream()
                .filter(j -> type == null || j.type().equals(type))
                .map(j -> new JobView(j.id(), j.type(), j.dedupeKey(), j.status(), j.attempts(), j.maxAttempts(),
                        j.runAt(), j.lastError(), j.updatedAt()))
                .toList();
    }

    @Override
    public boolean retryDead(UUID jobId) {
        return jobs.retryDead(jobId, clock.instant());
    }
}
