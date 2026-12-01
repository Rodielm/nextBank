-- Transactional outbox (ADR-0006). The event row is written in the SAME transaction that records the transfer
-- outcome, so "transfer completed/failed" is announced if and only if it actually became so.
create table outbox_event (
    id              uuid         primary key,           -- = eventId, the consumers' idempotency key
    event_type      varchar(64)  not null,
    event_version   integer      not null,
    aggregate_id    uuid         not null,
    payload         text         not null,
    correlation_id  varchar(64),
    occurred_at     timestamptz  not null,
    created_at      timestamptz  not null,
    published_at    timestamptz,
    attempts        integer      not null default 0,
    next_attempt_at timestamptz  not null,
    lock_token      uuid,
    locked_until    timestamptz
);
create index outbox_unpublished_idx on outbox_event (created_at) where published_at is null;
