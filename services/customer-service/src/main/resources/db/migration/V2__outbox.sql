-- Transactional outbox (ADR-0006). A row is written in the SAME transaction as the business change, so an
-- event exists if and only if its change committed. A relay publishes it afterwards (at-least-once).
create table outbox_event (
    id              uuid         primary key,           -- = eventId, the consumers' idempotency key
    event_type      varchar(64)  not null,
    event_version   integer      not null,
    aggregate_id    uuid         not null,
    payload         text         not null,              -- the complete envelope exactly as consumers receive it
    correlation_id  varchar(64),
    occurred_at     timestamptz  not null,
    created_at      timestamptz  not null,
    published_at    timestamptz,
    attempts        integer      not null default 0,
    next_attempt_at timestamptz  not null,
    lock_token      uuid,
    locked_until    timestamptz
);
-- the relay only ever looks at what is still unpublished
create index outbox_unpublished_idx on outbox_event (created_at) where published_at is null;
