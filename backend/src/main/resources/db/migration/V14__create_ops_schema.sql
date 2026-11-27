-- ops module: Kafka records that failed 3 attempts, kept for operators (Back-office API: dead letters).
CREATE SCHEMA ops;

CREATE TABLE ops.dead_letter (
    id          uuid        PRIMARY KEY,
    topic       text        NOT NULL,
    record_key  text,
    value       text        NOT NULL,
    error       text,
    received_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX dead_letter_topic_idx ON ops.dead_letter (topic, received_at DESC);
