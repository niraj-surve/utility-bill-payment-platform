-- billing module: a customer's linked biller accounts and the bills fetched for them.
-- user_id and biller_id belong to other modules, so they are plain columns (no cross-schema FKs).

CREATE SCHEMA billing;

CREATE TABLE billing.biller_account (
    id                   uuid        PRIMARY KEY,
    user_id              uuid        NOT NULL,
    biller_id            uuid        NOT NULL,
    consumer_number_enc  text        NOT NULL,   -- AES-256-GCM ciphertext (ADR-015)
    consumer_number_hash text        NOT NULL,   -- HMAC blind index, for lookups without decrypting
    nickname             text        CHECK (char_length(nickname) <= 40),
    version              bigint      NOT NULL DEFAULT 0,
    created_at           timestamptz NOT NULL DEFAULT now(),
    updated_at           timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, biller_id, consumer_number_hash)   -- FR-BL-3: no linking the same number twice
);

CREATE INDEX biller_account_user_idx ON billing.biller_account (user_id);

CREATE TABLE billing.bill (
    id                uuid          PRIMARY KEY,
    biller_account_id uuid          NOT NULL REFERENCES billing.biller_account (id),
    bill_ref          text          NOT NULL,                           -- the biller's bill number
    amount            numeric(14,2) NOT NULL CHECK (amount > 0),        -- exact rupees, never a float
    currency          char(3)       NOT NULL DEFAULT 'INR' CHECK (currency = 'INR'),
    bill_date         date,
    due_date          date          NOT NULL,
    status            text          NOT NULL CHECK (status IN ('UNPAID', 'PAID', 'OVERDUE')),
    payable           boolean       NOT NULL,
    raw_response      text          NOT NULL,                           -- FR-BF-4: the biller's own answer
    fetched_at        timestamptz   NOT NULL,
    version           bigint        NOT NULL DEFAULT 0,
    created_at        timestamptz   NOT NULL DEFAULT now(),
    updated_at        timestamptz   NOT NULL DEFAULT now(),
    UNIQUE (biller_account_id, bill_ref)                                -- fetching again updates, never duplicates
);

-- Upcoming bills for a customer (Database Design: Indexes).
CREATE INDEX bill_account_due_idx ON billing.bill (biller_account_id, due_date);
