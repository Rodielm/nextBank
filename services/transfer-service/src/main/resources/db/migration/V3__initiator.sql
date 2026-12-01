-- Security: every transfer belongs to the user who requested it (the JWT subject).
--  * only that user (or an admin) may read it,
--  * the ledger checks that user owns the source account,
--  * the idempotency key is scoped to that user, so one customer can never receive another's transfer by reusing a key.
-- Rows created before this migration get the nil UUID: nobody owns them, so only an admin can read them.
alter table transfer add column initiated_by uuid not null default '00000000-0000-0000-0000-000000000000';
alter table transfer alter column initiated_by drop default;

alter table transfer drop constraint transfer_idempotency_key_unique;
alter table transfer add constraint transfer_idempotency_scoped_to_initiator unique (initiated_by, idempotency_key);
