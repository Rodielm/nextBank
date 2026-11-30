-- Transfer context. The transfer row is also the durable work item: the processor claims PENDING rows.
-- All timestamps are UTC (timestamptz). Money is numeric(19,2).

create table transfer (
    id                    uuid          primary key,
    -- I9: one logical request, one transfer. Scope per caller arrives with authentication.
    idempotency_key       uuid          not null,
    request_fingerprint   varchar(64)   not null,
    from_account_id       uuid          not null,
    to_account_id         uuid          not null,
    amount                numeric(19,2) not null,
    currency              varchar(3)    not null check (currency ~ '^[A-Z]{3}$'),
    status                varchar(16)   not null check (status in ('PENDING', 'COMPLETED', 'FAILED')),
    failure_code          varchar(40),
    ledger_transaction_id uuid,
    -- trace id of the originating request: processing is asynchronous, so it must be stored to stay traceable
    correlation_id        varchar(64),
    -- work-queue columns: infrastructure concerns, deliberately absent from the domain model
    attempts              integer       not null default 0,
    next_attempt_at       timestamptz   not null,
    lock_token            uuid,
    locked_until          timestamptz,
    created_at            timestamptz   not null,
    updated_at            timestamptz   not null,
    constraint transfer_idempotency_key_unique unique (idempotency_key),
    constraint transfer_amount_positive check (amount > 0),
    constraint transfer_distinct_accounts check (from_account_id <> to_account_id),
    constraint transfer_completed_has_ledger_tx check ((status = 'COMPLETED') = (ledger_transaction_id is not null)),
    constraint transfer_failed_has_code check ((status = 'FAILED') = (failure_code is not null))
);

-- the claim query scans only work that is still due
create index transfer_pending_due_idx on transfer (next_attempt_at) where status = 'PENDING';
create index transfer_from_account_idx on transfer (from_account_id, created_at desc);
