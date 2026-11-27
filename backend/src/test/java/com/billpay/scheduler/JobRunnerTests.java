package com.billpay.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.billpay.TestcontainersConfiguration;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** ADR-009: jobs run once, retry with backoff, die after their attempts, and survive a vanished worker. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, JobRunnerTests.TestHandlers.class})
class JobRunnerTests {

    /** How each test job should behave, keyed by its dedupe key. */
    static final Map<String, String> BEHAVIOUR = new ConcurrentHashMap<>();
    static final Map<String, AtomicInteger> RUNS = new ConcurrentHashMap<>();

    @TestConfiguration
    static class TestHandlers {
        @Bean
        JobHandler testHandler() {
            return new JobHandler() {
                public String type() {
                    return "TEST";
                }

                public Result handle(Job job) {
                    RUNS.computeIfAbsent(job.dedupeKey(), k -> new AtomicInteger()).incrementAndGet();
                    return switch (BEHAVIOUR.getOrDefault(job.dedupeKey(), "done")) {
                        case "fail" -> throw new IllegalStateException("boom");
                        case "retry-now" -> new RetryAt(Instant.now(), "again");
                        default -> new Done();
                    };
                }
            };
        }
    }

    @Autowired
    Jobs jobs;

    @Autowired
    JdbcClient jdbc;

    @Test
    void aJobRunsOnceAndIsMarkedDone() {
        String key = "test:" + UUID.randomUUID();

        assertThat(jobs.schedule("TEST", key, Map.of("x", "1"), Instant.now(), 3)).isTrue();

        await().atMost(Duration.ofSeconds(5)).until(() -> "DONE".equals(status(key)));
        assertThat(RUNS.get(key)).hasValue(1);
    }

    @Test
    void schedulingTheSameKeyTwiceKeepsOneJob() {
        String key = "test:" + UUID.randomUUID();
        jobs.schedule("TEST", key, Map.of(), Instant.now().plusSeconds(3600), 3);

        assertThat(jobs.schedule("TEST", key, Map.of(), Instant.now(), 3)).isFalse();
        assertThat(jdbc.sql("SELECT count(*) FROM scheduler.job WHERE dedupe_key = :k").param("k", key)
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void aFailingJobRetriesThenDiesAfterItsAttempts() {
        String key = "test:" + UUID.randomUUID();
        BEHAVIOUR.put(key, "retry-now");

        jobs.schedule("TEST", key, Map.of(), Instant.now(), 3);

        await().atMost(Duration.ofSeconds(10)).until(() -> "DEAD".equals(status(key)));
        assertThat(RUNS.get(key)).hasValue(3);
    }

    @Test
    void anExceptionIsRetriedLaterWithBackoff() {
        String key = "test:" + UUID.randomUUID();
        BEHAVIOUR.put(key, "fail");

        jobs.schedule("TEST", key, Map.of(), Instant.now(), 5);

        await().atMost(Duration.ofSeconds(5)).until(() -> RUNS.containsKey(key));
        await().atMost(Duration.ofSeconds(5)).until(() -> "PENDING".equals(status(key)));
        Instant runAt = jdbc.sql("SELECT run_at FROM scheduler.job WHERE dedupe_key = :k").param("k", key)
                .query(java.time.OffsetDateTime.class).single().toInstant();
        assertThat(runAt).isAfter(Instant.now());   // backed off, not retried in a tight loop
        assertThat(jdbc.sql("SELECT last_error FROM scheduler.job WHERE dedupe_key = :k").param("k", key)
                .query(String.class).single()).contains("boom");
    }

    @Test
    void aJobWhoseWorkerVanishedIsRunAgain() {
        String key = "test:" + UUID.randomUUID();
        // As if a worker claimed it and crashed: RUNNING with a lease that already ended.
        jdbc.sql("""
                INSERT INTO scheduler.job (id, type, dedupe_key, run_at, status, attempts, max_attempts, lease_until)
                VALUES (:id, 'TEST', :k, now(), 'RUNNING', 1, 3, now() - interval '1 minute')
                """).param("id", UUID.randomUUID()).param("k", key).update();

        await().atMost(Duration.ofSeconds(40)).until(() -> "DONE".equals(status(key)));
    }

    private String status(String key) {
        return jdbc.sql("SELECT status FROM scheduler.job WHERE dedupe_key = :k").param("k", key).query(String.class).single();
    }
}
