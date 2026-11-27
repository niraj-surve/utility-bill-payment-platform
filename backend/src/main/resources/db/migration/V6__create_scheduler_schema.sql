-- scheduler module: database-backed jobs for retries and timed work (ADR-009).
-- A job survives restarts, runs on exactly one worker at a time and is visible to operators.

CREATE SCHEMA scheduler;

CREATE TABLE scheduler.job (
    id           uuid        PRIMARY KEY,
    type         text        NOT NULL,                    -- which handler runs it, e.g. BILLER_PAY
    dedupe_key   text        NOT NULL UNIQUE,             -- one job per business action: inserting twice does nothing
    payload      jsonb       NOT NULL DEFAULT '{}',
    run_at       timestamptz NOT NULL,                    -- not before this time
    status       text        NOT NULL DEFAULT 'PENDING'
                 CHECK (status IN ('PENDING', 'RUNNING', 'DONE', 'DEAD')),
    attempts     int         NOT NULL DEFAULT 0,
    max_attempts int         NOT NULL CHECK (max_attempts > 0),
    lease_until  timestamptz,                             -- a RUNNING job whose lease passed is retried
    last_error   text,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now()
);

-- The claim query: due PENDING jobs, oldest first (Database Design: Indexes).
CREATE INDEX job_due_idx ON scheduler.job (run_at) WHERE status = 'PENDING';

-- Operators list dead jobs; the sweeper finds expired leases.
CREATE INDEX job_status_idx ON scheduler.job (status, updated_at) WHERE status IN ('RUNNING', 'DEAD');
