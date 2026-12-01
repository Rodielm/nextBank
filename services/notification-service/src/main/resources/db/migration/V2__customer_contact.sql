-- Projection of customers' email addresses, learned from CustomerRegistered / CustomerEmailChanged events.
-- Only what this context needs to send mail is stored (data minimisation): no name, no status.
create table customer_contact (
    customer_id uuid         primary key,
    email       varchar(254) not null,
    occurred_at timestamptz  not null,   -- when the address became true at the source; the latest wins
    learned_at  timestamptz  not null
);
