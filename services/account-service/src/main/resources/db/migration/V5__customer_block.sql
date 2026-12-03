-- Local copy of one fact owned by the Customer context: is this customer blocked? (ADR-0015)
-- Fed by CustomerBlocked / CustomerUnblocked events. Last write wins by the event's own timestamp, so a duplicate
-- or reordered delivery cannot move the state backwards. Absence of a row means "not blocked".
create table customer_block (
    customer_id uuid        primary key,
    blocked     boolean     not null,
    as_of       timestamptz not null,   -- occurredAt of the event that set this state
    updated_at  timestamptz not null
);
