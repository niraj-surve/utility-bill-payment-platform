-- reconciliation module: a daily comparison of our payments, our ledger, the gateway and the billers.

CREATE SCHEMA reconciliation;

CREATE TABLE reconciliation.recon_run (
    id             uuid        PRIMARY KEY,
    run_date       date        NOT NULL UNIQUE,      -- one run per day: asking again returns the same run
    status         text        NOT NULL CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED')),
    payment_count  int         NOT NULL DEFAULT 0,
    mismatch_count int         NOT NULL DEFAULT 0,
    triggered_by   text        NOT NULL,
    started_at     timestamptz NOT NULL DEFAULT now(),
    finished_at    timestamptz
);

CREATE TABLE reconciliation.recon_item (
    id             uuid          PRIMARY KEY,
    run_id         uuid          NOT NULL REFERENCES reconciliation.recon_run (id),
    payment_id     uuid,                             -- null for LEDGER_IMBALANCE
    result         text          NOT NULL CHECK (result IN ('MATCHED', 'MISSING_LEDGER_ENTRY', 'MISSING_AT_BILLER',
                       'MISSING_AT_GATEWAY', 'REFUNDED_BUT_BILLER_PAID', 'AMOUNT_MISMATCH', 'LEDGER_IMBALANCE')),
    gateway_amount numeric(14,2),
    ledger_amount  numeric(14,2),
    biller_amount  numeric(14,2),
    detail         text,
    status         text          NOT NULL CHECK (status IN ('MATCHED', 'OPEN', 'RESOLVED', 'ESCALATED')),
    resolution     text,
    resolved_by    text,
    created_at     timestamptz   NOT NULL DEFAULT now(),
    UNIQUE (run_id, payment_id)
);

CREATE INDEX recon_item_review_idx ON reconciliation.recon_item (run_id, result);   -- Database Design: Indexes
CREATE INDEX recon_item_open_idx ON reconciliation.recon_item (status) WHERE status = 'OPEN';
