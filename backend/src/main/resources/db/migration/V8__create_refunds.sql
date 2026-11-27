-- payments module: refunds, and the second-operator approval for large operator refunds.

CREATE TABLE payments.refund (
    id                 uuid          PRIMARY KEY,
    payment_id         uuid          NOT NULL UNIQUE REFERENCES payments.payment (id),  -- one refund per payment in v1
    amount             numeric(14,2) NOT NULL CHECK (amount > 0),
    status             text          NOT NULL CHECK (status IN ('AWAITING_APPROVAL', 'REQUESTED', 'CREATED', 'PROCESSED', 'FAILED')),
    reason             text          NOT NULL,
    requested_by       text          NOT NULL,                  -- SYSTEM or an operator's user id
    razorpay_refund_id text          UNIQUE,
    idempotency_key    text          NOT NULL UNIQUE,           -- sent to the gateway: a retry never refunds twice
    created_at         timestamptz   NOT NULL DEFAULT now(),
    updated_at         timestamptz   NOT NULL DEFAULT now()
);

CREATE TABLE payments.refund_approval (
    id          uuid        PRIMARY KEY,
    refund_id   uuid        NOT NULL REFERENCES payments.refund (id),
    approver_id text        NOT NULL,
    decision    text        NOT NULL CHECK (decision IN ('APPROVED', 'REJECTED')),
    reason      text,
    decided_at  timestamptz NOT NULL DEFAULT now(),
    UNIQUE (refund_id)
);

-- Security Design: the second approver must be a different person. Enforced by the database too.
CREATE FUNCTION payments.assert_second_approver() RETURNS trigger AS $$
BEGIN
    IF NEW.approver_id = (SELECT requested_by FROM payments.refund WHERE id = NEW.refund_id) THEN
        RAISE EXCEPTION 'the approver must be a different person from the requester';
    END IF;
    RETURN NEW;
END $$ LANGUAGE plpgsql;

CREATE TRIGGER refund_approval_second_person BEFORE INSERT ON payments.refund_approval
    FOR EACH ROW EXECUTE FUNCTION payments.assert_second_approver();
