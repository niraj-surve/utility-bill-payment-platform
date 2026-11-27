-- ledger module: double-entry book of every money movement. Insert-only and always balanced,
-- enforced by the database itself (Database Design: Integrity rules).

CREATE SCHEMA ledger;

CREATE TABLE ledger.ledger_account (
    id   uuid PRIMARY KEY,
    code text NOT NULL UNIQUE,
    name text NOT NULL,
    type text NOT NULL CHECK (type IN ('ASSET', 'LIABILITY', 'REVENUE'))
);

INSERT INTO ledger.ledger_account (id, code, name, type) VALUES
    ('019ac400-0000-7000-8000-00000000a001', 'GATEWAY_CLEARING', 'Money held at the payment gateway', 'ASSET'),
    ('019ac400-0000-7000-8000-00000000a002', 'USER_FUNDS', 'Customer money received, not yet passed on', 'LIABILITY'),
    ('019ac400-0000-7000-8000-00000000a003', 'BILLER_PAYABLE', 'Owed to billers for confirmed payments', 'LIABILITY'),
    ('019ac400-0000-7000-8000-00000000a004', 'PLATFORM_FEE', 'Convenience fees earned', 'REVENUE'),
    ('019ac400-0000-7000-8000-00000000a005', 'REFUND_CLEARING', 'Refunds started, not yet settled', 'LIABILITY');

CREATE TABLE ledger.ledger_transaction (
    id         uuid        PRIMARY KEY,
    payment_id uuid        NOT NULL,                               -- payments module: a plain column
    kind       text        NOT NULL CHECK (kind IN ('CAPTURE', 'BILLER_PAY', 'FEE', 'REFUND', 'REFUND_SETTLED')),
    memo       text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (payment_id, kind)                                      -- single-shot: a retry never posts twice
);

CREATE TABLE ledger.ledger_entry (
    entry_no       bigint        GENERATED ALWAYS AS IDENTITY PRIMARY KEY,   -- strict order
    transaction_id uuid          NOT NULL REFERENCES ledger.ledger_transaction (id),
    account_id     uuid          NOT NULL REFERENCES ledger.ledger_account (id),
    amount         numeric(14,2) NOT NULL CHECK (amount > 0),
    currency       char(3)       NOT NULL DEFAULT 'INR' CHECK (currency = 'INR'),
    side           text          NOT NULL CHECK (side IN ('DEBIT', 'CREDIT')),
    created_at     timestamptz   NOT NULL DEFAULT now()
);

CREATE INDEX ledger_entry_transaction_idx ON ledger.ledger_entry (transaction_id);
CREATE INDEX ledger_transaction_payment_idx ON ledger.ledger_transaction (payment_id);

-- Debits must equal credits within each transaction. The check runs at COMMIT (deferred), so all
-- legs can be inserted first; an unbalanced transaction cannot be committed at all.
CREATE FUNCTION ledger.assert_balanced() RETURNS trigger AS $$
BEGIN
    IF (SELECT COALESCE(SUM(CASE side WHEN 'DEBIT' THEN amount ELSE -amount END), 0)
          FROM ledger.ledger_entry WHERE transaction_id = NEW.transaction_id) <> 0 THEN
        RAISE EXCEPTION 'ledger transaction % is not balanced', NEW.transaction_id;
    END IF;
    RETURN NULL;
END $$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER entry_balanced
    AFTER INSERT ON ledger.ledger_entry
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger.assert_balanced();

-- Insert-only: history is never rewritten. Mistakes are corrected with new, opposite entries.
CREATE FUNCTION public.forbid_change() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% on %.% is not allowed: this table is insert-only', TG_OP, TG_TABLE_SCHEMA, TG_TABLE_NAME;
END $$ LANGUAGE plpgsql;

CREATE TRIGGER ledger_entry_insert_only BEFORE UPDATE OR DELETE ON ledger.ledger_entry
    FOR EACH ROW EXECUTE FUNCTION public.forbid_change();
CREATE TRIGGER ledger_entry_no_truncate BEFORE TRUNCATE ON ledger.ledger_entry
    FOR EACH STATEMENT EXECUTE FUNCTION public.forbid_change();
CREATE TRIGGER ledger_transaction_insert_only BEFORE UPDATE OR DELETE ON ledger.ledger_transaction
    FOR EACH ROW EXECUTE FUNCTION public.forbid_change();

-- The payment timeline is insert-only too.
CREATE TRIGGER payment_state_history_insert_only BEFORE UPDATE OR DELETE ON payments.payment_state_history
    FOR EACH ROW EXECUTE FUNCTION public.forbid_change();
