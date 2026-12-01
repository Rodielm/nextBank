-- One immutable decision per transfer (ADR-0013). The primary key is the saga's idempotency key.
create table risk_assessment (
    transfer_id     uuid          primary key,
    initiated_by    uuid          not null,
    from_account_id uuid          not null,
    to_account_id   uuid          not null,
    amount          numeric(19,2) not null check (amount > 0),
    currency        varchar(3)    not null check (currency ~ '^[A-Z]{3}$'),
    decision        varchar(16)   not null check (decision in ('APPROVED', 'REJECTED')),
    reason_code     varchar(32),
    assessed_at     timestamptz   not null,
    constraint risk_reason_matches_decision check ((decision = 'REJECTED') = (reason_code is not null))
);
-- velocity and daily rules only ever look at one initiator's recent APPROVED rows
create index risk_assessment_initiator_idx on risk_assessment (initiated_by, assessed_at desc) where decision = 'APPROVED';
-- assessments are decisions of record: never changed or removed
create function forbid_assessment_mutation() returns trigger language plpgsql as $$
begin
    raise exception '% on risk_assessment is not allowed: decisions are immutable', tg_op using errcode = '55000';
end $$;
create trigger risk_assessment_immutable before update or delete on risk_assessment
    for each row execute function forbid_assessment_mutation();
