-- audit module: the append-only record of who did what (FR-OP-7, ADR-019).

CREATE SCHEMA audit;

CREATE TABLE audit.audit_event (
    id          bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id    text        NOT NULL,            -- a user id, or SYSTEM / WEBHOOK / BILLER
    actor_role  text        NOT NULL,
    action      text        NOT NULL,            -- e.g. PAYMENT_STATE_CHANGED, REFUND_APPROVED, USER_DEACTIVATED
    entity_type text        NOT NULL,            -- e.g. PAYMENT, REFUND, USER, BILLER, DISPUTE
    entity_id   text        NOT NULL,
    detail      jsonb       NOT NULL DEFAULT '{}',   -- before/after values and the reason
    ip          text,
    created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX audit_event_entity_idx ON audit.audit_event (entity_type, entity_id, created_at);
CREATE INDEX audit_event_actor_idx ON audit.audit_event (actor_id, created_at);
CREATE INDEX audit_event_time_idx ON audit.audit_event (created_at);

CREATE TRIGGER audit_event_insert_only BEFORE UPDATE OR DELETE ON audit.audit_event
    FOR EACH ROW EXECUTE FUNCTION public.forbid_change();
CREATE TRIGGER audit_event_no_truncate BEFORE TRUNCATE ON audit.audit_event
    FOR EACH STATEMENT EXECUTE FUNCTION public.forbid_change();
