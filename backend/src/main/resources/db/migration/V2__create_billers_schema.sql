-- billers module: the registry of billers customers can pay.
-- Connection details (address, API key) differ per environment, so they live in configuration
-- (billpay.billers.<code>.*), not in this table; the table holds the business facts only.

CREATE SCHEMA billers;

CREATE TABLE billers.biller (
    id         uuid        PRIMARY KEY,
    code       text        NOT NULL UNIQUE,                 -- stable key used in configuration
    name       text        NOT NULL,
    category   text        NOT NULL
               CHECK (category IN ('ELECTRICITY', 'WATER', 'BROADBAND')),
    status     text        NOT NULL DEFAULT 'ACTIVE'
               CHECK (status IN ('ACTIVE', 'DISABLED')),    -- a supervisor can disable a biller
    fee_policy jsonb       NOT NULL DEFAULT '{"type": "PERCENT", "rate": "1.00"}',  -- 1% convenience fee
    version    bigint      NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- Reference data needed in every environment. The water and broadband billers join in phase 3.
INSERT INTO billers.biller (id, code, name, category)
VALUES ('019ac400-0000-7000-8000-000000000001', 'MOCK_ELECTRICITY', 'Mock Electricity Board', 'ELECTRICITY');
