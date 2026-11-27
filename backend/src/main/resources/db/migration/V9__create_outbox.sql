-- shared kernel: the transactional outbox (ADR-006) and the consumer de-duplication table (ADR-008).

CREATE TABLE public.outbox (
    id           bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,   -- publish order
    event_id     uuid        NOT NULL UNIQUE,
    aggregate_id uuid        NOT NULL,                                     -- the Kafka key (payment id)
    topic        text        NOT NULL,
    event_type   text        NOT NULL,
    payload      jsonb       NOT NULL,
    occurred_at  timestamptz NOT NULL,
    published_at timestamptz
);

-- The publisher's next batch (Database Design: Indexes).
CREATE INDEX outbox_unpublished_idx ON public.outbox (id) WHERE published_at IS NULL;

-- Marking a row published is the only change allowed; the event itself never changes.
CREATE FUNCTION public.outbox_only_publish() RETURNS trigger AS $$
BEGIN
    IF NEW.id <> OLD.id OR NEW.event_id <> OLD.event_id OR NEW.aggregate_id <> OLD.aggregate_id
       OR NEW.topic <> OLD.topic OR NEW.event_type <> OLD.event_type OR NEW.payload <> OLD.payload
       OR NEW.occurred_at <> OLD.occurred_at OR OLD.published_at IS NOT NULL THEN
        RAISE EXCEPTION 'outbox rows are insert-only; only published_at may be set, once';
    END IF;
    RETURN NEW;
END $$ LANGUAGE plpgsql;

CREATE TRIGGER outbox_insert_only BEFORE UPDATE ON public.outbox
    FOR EACH ROW EXECUTE FUNCTION public.outbox_only_publish();

-- A consumer inserts (consumer, event_id) in the same transaction as its work; a duplicate means
-- the event was already handled.
CREATE TABLE public.processed_event (
    consumer     text        NOT NULL,
    event_id     uuid        NOT NULL,
    processed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, event_id)
);
