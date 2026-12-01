-- Customer profiles. The id is the identity provider's subject (ADR-0012): this service never mints identities.
create table customer (
    id          uuid         primary key,
    full_name   varchar(120) not null,
    email       varchar(254) not null,
    status      varchar(16)  not null,
    created_at  timestamptz  not null,
    updated_at  timestamptz  not null,
    constraint customer_status_ck check (status in ('ACTIVE', 'BLOCKED')),
    constraint customer_email_normalised_ck check (email = lower(btrim(email)) and position('@' in email) > 1)
);
-- One profile per address, compared case-insensitively (the application also lower-cases; the database is the
-- authority, so a second replica or a manual insert cannot create a duplicate).
create unique index customer_email_uk on customer (lower(email));
