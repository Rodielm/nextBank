-- Notification context. Three tables, three jobs:
--   inbox          : which events were already handled (consumer idempotency, at-least-once delivery)
--   account_owner  : a local projection of "who owns this account", learned from AccountOpened events
--   notification   : what must be told to whom, and the delivery state (also the durable sender queue)

create table inbox (
    event_id     uuid        primary key,   -- the producer's eventId: the idempotency key
    processed_at timestamptz not null
);

create table account_owner (
    account_id  uuid        primary key,
    customer_id uuid        not null,
    learned_at  timestamptz not null
);

create table notification (
    id               uuid         primary key,
    event_id         uuid         not null,
    customer_id      uuid         not null,
    kind             varchar(32)  not null check (kind in ('TRANSFER_SENT', 'TRANSFER_RECEIVED', 'TRANSFER_FAILED')),
    to_address       varchar(254) not null,
    subject          varchar(200) not null,
    body             text         not null,
    status           varchar(16)  not null check (status in ('PENDING', 'SENT', 'FAILED')),
    attempts         integer      not null default 0,
    last_error       varchar(500),
    next_attempt_at  timestamptz  not null,
    lock_token       uuid,
    locked_until     timestamptz,
    created_at       timestamptz  not null,
    sent_at          timestamptz,
    -- a second line of defence against duplicates, independent of the inbox
    constraint notification_once_per_event unique (event_id, customer_id, kind),
    constraint notification_sent_has_time check ((status = 'SENT') = (sent_at is not null))
);
create index notification_due_idx on notification (next_attempt_at) where status = 'PENDING';
