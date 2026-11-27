-- disputes module: a customer- or biller-raised dispute on a payment, and its thread (FR-OP-9).

CREATE SCHEMA disputes;

CREATE TABLE disputes.dispute (
    id              uuid        PRIMARY KEY,
    payment_id      uuid        NOT NULL,                 -- payments module: a plain column
    user_id         uuid        NOT NULL,                 -- the customer who made the payment
    biller_id       uuid        NOT NULL,
    opened_by       uuid        NOT NULL,
    raised_by_role  text        NOT NULL CHECK (raised_by_role IN ('CUSTOMER', 'BILLER_USER')),
    status          text        NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'INVESTIGATING', 'RESOLVED', 'REJECTED')),
    reason          text        NOT NULL,
    description     text        NOT NULL,
    resolution      text,
    resolved_by     uuid,
    recon_item_id   uuid,
    idempotency_key text        NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (opened_by, idempotency_key)
);

-- One open dispute per payment (DISPUTE_ALREADY_OPEN), enforced by the database.
CREATE UNIQUE INDEX dispute_one_open_per_payment ON disputes.dispute (payment_id) WHERE status IN ('OPEN', 'INVESTIGATING');
CREATE INDEX dispute_queue_idx ON disputes.dispute (status, created_at);   -- operator queue (Database Design: Indexes)

CREATE TABLE disputes.dispute_comment (
    id          uuid        PRIMARY KEY,
    dispute_id  uuid        NOT NULL REFERENCES disputes.dispute (id),
    author_id   uuid        NOT NULL,
    author_role text        NOT NULL,
    body        text        NOT NULL CHECK (char_length(body) BETWEEN 1 AND 4000),
    visibility  text        NOT NULL CHECK (visibility IN ('SHARED', 'INTERNAL')),   -- INTERNAL: staff only
    created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX dispute_comment_thread_idx ON disputes.dispute_comment (dispute_id, created_at);
