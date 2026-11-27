-- payments module: the payment aggregate, its state history, Razorpay orders and webhooks, receipts.
-- user_id, bill_id and biller_id belong to other modules: plain columns, no cross-schema FKs.

CREATE SCHEMA payments;

CREATE TABLE payments.payment (
    id               uuid          PRIMARY KEY,                       -- also the reference sent to the biller
    user_id          uuid          NOT NULL,
    bill_id          uuid          NOT NULL,
    biller_id        uuid          NOT NULL,
    amount           numeric(14,2) NOT NULL CHECK (amount > 0),       -- the bill amount; never partial
    fee              numeric(14,2) NOT NULL CHECK (fee >= 0),         -- 1% convenience fee
    currency         char(3)       NOT NULL DEFAULT 'INR' CHECK (currency = 'INR'),
    state            text          NOT NULL CHECK (state IN ('INITIATED', 'GATEWAY_PAID', 'BILLER_CONFIRMED',
                         'COMPLETED', 'BILLER_UNKNOWN', 'FAILED', 'REFUND_PENDING', 'REFUNDED', 'MANUAL_REVIEW')),
    idempotency_key  text          NOT NULL,
    request_hash     text          NOT NULL,                          -- same key with a different body is refused
    state_entered_at timestamptz   NOT NULL,
    version          bigint        NOT NULL DEFAULT 0,
    created_at       timestamptz   NOT NULL DEFAULT now(),
    updated_at       timestamptz   NOT NULL DEFAULT now(),
    UNIQUE (user_id, idempotency_key)                                 -- one payment per idempotency key
);

-- At most one live payment per bill: the database itself refuses paying a bill twice, even when two
-- requests race. FAILED and REFUNDED payments do not count, so the bill can be paid again after them.
CREATE UNIQUE INDEX payment_one_live_per_bill ON payments.payment (bill_id)
    WHERE state NOT IN ('FAILED', 'REFUNDED');

-- The stuck-payment sweep and operator queue; small because most rows are terminal.
CREATE INDEX payment_open_idx ON payments.payment (state_entered_at)
    WHERE state NOT IN ('COMPLETED', 'REFUNDED', 'FAILED');

-- A customer's history, newest first.
CREATE INDEX payment_user_created_idx ON payments.payment (user_id, created_at DESC);

-- Insert-only trail of every state change (the timeline the customer and operators see).
CREATE TABLE payments.payment_state_history (
    id         uuid        PRIMARY KEY,
    payment_id uuid        NOT NULL REFERENCES payments.payment (id),
    from_state text,
    to_state   text        NOT NULL,
    reason     text        NOT NULL,
    actor      text        NOT NULL,                                   -- SYSTEM, WEBHOOK, a user id, ...
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX payment_state_history_payment_idx ON payments.payment_state_history (payment_id, created_at);

-- One Razorpay order per payment attempt.
CREATE TABLE payments.gateway_order (
    id                  uuid        PRIMARY KEY,
    payment_id          uuid        NOT NULL REFERENCES payments.payment (id),
    razorpay_order_id   text        NOT NULL UNIQUE,
    amount_paise        bigint      NOT NULL CHECK (amount_paise > 0),  -- Razorpay counts in paise
    status              text        NOT NULL CHECK (status IN ('CREATED', 'PAID', 'FAILED')),
    razorpay_payment_id text,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX gateway_order_payment_idx ON payments.gateway_order (payment_id);

-- Every webhook exactly as received: deduplication by Razorpay's event id, and evidence in a dispute.
CREATE TABLE payments.gateway_event (
    id           uuid        PRIMARY KEY,
    event_id     text        NOT NULL UNIQUE,                          -- x-razorpay-event-id
    type         text        NOT NULL,
    order_id     text,
    payload      jsonb       NOT NULL,
    received_at  timestamptz NOT NULL DEFAULT now(),
    processed_at timestamptz,
    outcome      text
);

-- Issued when a payment completes.
CREATE TABLE payments.receipt (
    id              uuid        PRIMARY KEY,
    payment_id      uuid        NOT NULL UNIQUE REFERENCES payments.payment (id),
    receipt_number  text        NOT NULL UNIQUE,
    biller_receipt  text        NOT NULL,                              -- the biller's own confirmation number
    issued_at       timestamptz NOT NULL DEFAULT now()
);
