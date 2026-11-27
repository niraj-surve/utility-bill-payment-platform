-- identity module: binds a biller-portal login to exactly one biller (FR-ID-5).
-- biller_id points at billers.biller, which belongs to another module, so it is a plain column:
-- foreign keys stay inside a module's schema (Database Design: Integrity rules).

CREATE TABLE identity.biller_user (
    id         uuid        PRIMARY KEY,
    user_id    uuid        NOT NULL UNIQUE REFERENCES identity.app_user (id),  -- one biller per login
    biller_id  uuid        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX biller_user_biller_idx ON identity.biller_user (biller_id);
