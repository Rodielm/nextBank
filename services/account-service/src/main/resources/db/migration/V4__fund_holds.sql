-- Fund holds (ADR-0013): money set aside for a transfer that is waiting for a risk decision.
-- available balance = balance - reserved. `reserved` is the denormalised sum of the HELD holds of the account.
alter table account add column reserved numeric(19,2) not null default 0;
-- last line of defence: nobody can spend money that is on hold, whatever code path tries it
alter table account add constraint account_reserved_ck check (reserved >= 0 and (kind = 'FUNDING' or reserved <= balance));

create table fund_hold (
    transfer_id   uuid          primary key,                        -- the saga's id: one hold per transfer
    account_id    uuid          not null references account (id),   -- source of the money
    to_account_id uuid          not null references account (id),
    initiated_by  uuid          not null,
    amount        numeric(19,2) not null check (amount > 0),
    currency      varchar(3)    not null check (currency ~ '^[A-Z]{3}$'),
    status        varchar(16)   not null check (status in ('HELD', 'SETTLED', 'RELEASED')),
    created_at    timestamptz   not null,
    expires_at    timestamptz   not null,
    resolved_at   timestamptz,
    constraint fund_hold_resolved_ck check ((status = 'HELD') = (resolved_at is null)),
    constraint fund_hold_distinct_accounts check (account_id <> to_account_id)
);
create index fund_hold_expiry_idx on fund_hold (expires_at) where status = 'HELD';
create index fund_hold_account_idx on fund_hold (account_id) where status = 'HELD';
