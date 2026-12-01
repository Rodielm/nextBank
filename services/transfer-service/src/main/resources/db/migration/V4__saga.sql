-- Risk-reviewed transfers (ADR-0013): the saga's position is part of the durable work item.
-- NULL saga_step = the plain single-transaction path. Decided when the transfer is accepted and never changed, so
-- a later change of the review threshold cannot reroute a transfer that is already in flight.
alter table transfer add column saga_step varchar(16)
    check (saga_step in ('RESERVE', 'ASSESS', 'SETTLE', 'RELEASE'));
-- the failure to record once the compensation (release) has finished; decided BEFORE releasing
alter table transfer add column pending_failure varchar(40);

alter table transfer add constraint transfer_pending_failure_only_when_releasing
    check (pending_failure is null or saga_step = 'RELEASE');
alter table transfer add constraint transfer_releasing_has_pending_failure
    check (status <> 'PENDING' or saga_step is distinct from 'RELEASE' or pending_failure is not null);
