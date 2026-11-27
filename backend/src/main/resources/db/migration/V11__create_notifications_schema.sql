-- notifications module: messages sent, customer preferences and planned bill reminders.

CREATE SCHEMA notifications;

CREATE TABLE notifications.notification (
    id         uuid        PRIMARY KEY,
    user_id    uuid        NOT NULL,
    channel    text        NOT NULL CHECK (channel IN ('EMAIL', 'IN_APP')),
    template   text        NOT NULL,
    title      text        NOT NULL,
    body       text        NOT NULL,
    status     text        NOT NULL CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    dedupe_key text        NOT NULL,            -- the event or reminder it came from
    link       text,                            -- where the in-app message points (e.g. /payments/{id})
    sent_at    timestamptz,
    read_at    timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, channel, dedupe_key)       -- one message per event per channel, even if the event repeats
);

CREATE INDEX notification_inbox_idx ON notifications.notification (user_id, created_at DESC) WHERE channel = 'IN_APP';

CREATE TABLE notifications.notification_preference (
    user_id           uuid    PRIMARY KEY,
    reminders_enabled boolean NOT NULL DEFAULT true,
    quiet_start       time    NOT NULL DEFAULT '21:00',
    quiet_end         time    NOT NULL DEFAULT '08:00',
    time_zone         text    NOT NULL DEFAULT 'Asia/Kolkata',
    updated_at        timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE notifications.reminder (
    id         uuid        PRIMARY KEY,
    bill_id    uuid        NOT NULL,
    user_id    uuid        NOT NULL,
    kind       text        NOT NULL CHECK (kind IN ('DUE_IN_3_DAYS', 'DUE_TODAY', 'OVERDUE')),
    send_at    timestamptz NOT NULL,
    status     text        NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'SKIPPED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (bill_id, kind)
);
