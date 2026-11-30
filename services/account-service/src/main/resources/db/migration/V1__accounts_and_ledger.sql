-- Account & Ledger schema. All timestamps are UTC (timestamptz). Money is numeric(19,2), never floating point.

create table account (
    id          uuid          primary key,
    customer_id uuid,
    kind        varchar(16)   not null check (kind in ('CUSTOMER', 'FUNDING')),
    currency    varchar(3)    not null check (currency ~ '^[A-Z]{3}$'),
    status      varchar(16)   not null check (status in ('OPEN', 'FROZEN', 'CLOSED')),
    balance     numeric(19,2) not null,
    version     bigint        not null,
    opened_at   timestamptz   not null,
    -- I4 last line of defence: customers can never be overdrawn; only FUNDING may be negative
    constraint account_no_overdraft check (kind = 'FUNDING' or balance >= 0),
    constraint account_owner check ((kind = 'CUSTOMER') = (customer_id is not null))
);
create index account_customer_idx on account (customer_id) where customer_id is not null;
create unique index account_one_funding_per_currency on account (currency) where kind = 'FUNDING';

create table journal_transaction (
    id         uuid        primary key,
    reference  uuid        not null,
    type       varchar(16) not null,
    currency   varchar(3)  not null check (currency ~ '^[A-Z]{3}$'),
    created_at timestamptz not null,
    -- I9: the business reference can produce at most one journal transaction
    constraint journal_reference_unique unique (reference)
);

create table ledger_entry (
    id             uuid          primary key,
    transaction_id uuid          not null references journal_transaction (id),
    account_id     uuid          not null references account (id),
    amount         numeric(19,2) not null check (amount <> 0),
    created_at     timestamptz   not null
);
create index ledger_entry_account_idx on ledger_entry (account_id, created_at desc, id desc);
create index ledger_entry_transaction_idx on ledger_entry (transaction_id);

-- I6: the ledger is append-only. Corrections are compensating journal transactions.
create function forbid_ledger_mutation() returns trigger language plpgsql as $$
begin
    raise exception '% on % is not allowed: the ledger is append-only', tg_op, tg_table_name
        using errcode = '55000';
end $$;

create trigger ledger_entry_append_only before update or delete on ledger_entry
    for each row execute function forbid_ledger_mutation();
create trigger journal_transaction_append_only before update or delete on journal_transaction
    for each row execute function forbid_ledger_mutation();
create trigger ledger_entry_no_truncate before truncate on ledger_entry
    for each statement execute function forbid_ledger_mutation();
create trigger journal_transaction_no_truncate before truncate on journal_transaction
    for each statement execute function forbid_ledger_mutation();

-- I5/I8: every journal transaction must sum to zero. Checked at COMMIT, after all its entries are inserted.
create function check_journal_balanced() returns trigger language plpgsql as $$
declare
    total numeric;
begin
    select coalesce(sum(amount), 0) into total from ledger_entry where transaction_id = new.transaction_id;
    if total <> 0 then
        raise exception 'journal transaction % is unbalanced (sum = %)', new.transaction_id, total
            using errcode = '23514';
    end if;
    return null;
end $$;

create constraint trigger journal_must_balance after insert on ledger_entry
    deferrable initially deferred for each row execute function check_journal_balanced();
