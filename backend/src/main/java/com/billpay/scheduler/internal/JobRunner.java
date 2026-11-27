package com.billpay.scheduler.internal;

import com.billpay.scheduler.JobHandler;
import com.billpay.scheduler.Jobs;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Runs due jobs (ADR-009). Every second it claims a few due jobs and runs each with its handler;
 * every 30 seconds it returns jobs whose worker vanished to the queue. Failures retry with
 * exponential backoff plus jitter (a random spread, so many failing jobs do not all retry at the
 * same instant); after max attempts a job is DEAD and listed for operators.
 */
@Service
class JobRunner implements Jobs {

    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);
    static final Duration LEASE = Duration.ofMinutes(2);

    private final JobRepository jobs;
    private final Map<String, JobHandler> handlers;
    private final Clock clock;
    private final boolean enabled;

    JobRunner(JobRepository jobs, List<JobHandler> handlers, Clock clock,
            @Value("${billpay.jobs.enabled:true}") boolean enabled) {
        this.jobs = jobs;
        this.handlers = handlers.stream().collect(Collectors.toMap(JobHandler::type, Function.identity()));
        this.clock = clock;
        this.enabled = enabled;
    }

    @Override
    public boolean schedule(String type, String dedupeKey, Map<String, String> payload, Instant runAt, int maxAttempts) {
        return jobs.insert(type, dedupeKey, payload, runAt, maxAttempts);
    }

    @Override
    public boolean runNow(String dedupeKey) {
        return jobs.runNow(dedupeKey, clock.instant());
    }

    @Scheduled(fixedDelayString = "${billpay.jobs.poll-interval:PT1S}")
    void runDue() {
        if (!enabled) {
            return;
        }
        Instant now = clock.instant();
        for (JobRepository.ClaimedJob job : jobs.claimDue(now, now.plus(LEASE), 10)) {
            run(job);
        }
    }

    @Scheduled(fixedDelayString = "PT30S")
    void releaseExpiredLeases() {
        if (enabled) {
            int released = jobs.releaseExpiredLeases(clock.instant());
            if (released > 0) {
                log.warn("Returned {} jobs with an expired lease to the queue", released);
            }
        }
    }

    void run(JobRepository.ClaimedJob claimed) {
        JobHandler handler = handlers.get(claimed.type());
        Instant now = clock.instant();
        if (handler == null) {
            jobs.markDead(claimed.id(), "No handler for job type " + claimed.type(), now);
            return;
        }
        JobHandler.Job job = new JobHandler.Job(claimed.id(), claimed.type(), claimed.dedupeKey(), claimed.payload(),
                claimed.attempts(), claimed.maxAttempts());
        JobHandler.Result result;
        try {
            result = handler.handle(job);
        } catch (RuntimeException e) {
            log.warn("Job {} ({}) attempt {} failed: {}", claimed.dedupeKey(), claimed.type(), claimed.attempts(), e.toString());
            result = new JobHandler.RetryLater(e.toString());
        }
        switch (result) {
            case JobHandler.Done done -> jobs.markDone(claimed.id(), clock.instant());
            case JobHandler.Dead dead -> {
                log.error("Job {} ({}) is dead: {}", claimed.dedupeKey(), claimed.type(), dead.reason());
                jobs.markDead(claimed.id(), dead.reason(), clock.instant());
            }
            case JobHandler.RetryAt retry -> retryOrDie(claimed, retry.when(), retry.reason());
            case JobHandler.RetryLater retry -> retryOrDie(claimed, clock.instant().plus(backoff(claimed.attempts())), retry.reason());
        }
    }

    private void retryOrDie(JobRepository.ClaimedJob claimed, Instant when, String reason) {
        if (claimed.attempts() >= claimed.maxAttempts()) {
            log.error("Job {} ({}) used all {} attempts: {}", claimed.dedupeKey(), claimed.type(), claimed.maxAttempts(), reason);
            jobs.markDead(claimed.id(), reason, clock.instant());
        } else {
            jobs.reschedule(claimed.id(), when, reason, clock.instant());
        }
    }

    /** 2^attempt seconds (2, 4, 8, ...), at most 30 minutes, plus up to 20% random jitter. */
    static Duration backoff(int attempt) {
        long seconds = Math.min(1L << Math.min(attempt, 20), Duration.ofMinutes(30).toSeconds());
        long jitter = (long) (seconds * 0.2 * ThreadLocalRandom.current().nextDouble());
        return Duration.ofSeconds(seconds + jitter);
    }
}
