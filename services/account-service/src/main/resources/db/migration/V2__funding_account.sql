-- Reference data: the single EUR counter-party of simulated funding (ADR-0003). Fixed id so it is stable.
insert into account (id, customer_id, kind, currency, status, balance, version, opened_at)
values ('00000000-0000-0000-0000-000000000001', null, 'FUNDING', 'EUR', 'OPEN', 0.00, 0, now());
