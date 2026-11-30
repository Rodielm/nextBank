package com.nextbank.account.domain;

import java.time.Instant;
import java.util.Currency;
import java.util.Objects;

/**
 * Account aggregate. The balance is derived state kept in step with the ledger inside one transaction
 * (ADR-0003). Every balance change goes through {@link #apply(Money)}, which enforces the rules.
 */
public final class Account {

    private final AccountId id;
    private final CustomerId customerId; // null for the FUNDING account
    private final AccountKind kind;
    private final Currency currency;
    private final Instant openedAt;
    private AccountStatus status;
    private Money balance;

    private Account(AccountId id, CustomerId customerId, AccountKind kind, Currency currency,
            AccountStatus status, Money balance, Instant openedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.currency = Objects.requireNonNull(currency, "currency");
        this.status = Objects.requireNonNull(status, "status");
        this.balance = Objects.requireNonNull(balance, "balance");
        this.openedAt = Objects.requireNonNull(openedAt, "openedAt");
        this.customerId = customerId;
        if ((kind == AccountKind.CUSTOMER) != (customerId != null)) {
            throw new InvalidAccountStateException("Only CUSTOMER accounts have an owner");
        }
        if (!balance.currency().equals(currency)) {
            throw new CurrencyMismatchException(balance.currency(), currency);
        }
    }

    public static Account open(AccountId id, CustomerId customerId, Currency currency, Instant now) {
        Objects.requireNonNull(customerId, "customerId");
        return new Account(id, customerId, AccountKind.CUSTOMER, currency, AccountStatus.OPEN,
                Money.zero(currency), now);
    }

    public static Account funding(AccountId id, Currency currency, Instant now) {
        return new Account(id, null, AccountKind.FUNDING, currency, AccountStatus.OPEN, Money.zero(currency), now);
    }

    /** Rebuilds an aggregate from persisted state, without re-running business transitions. */
    public static Account restore(AccountId id, CustomerId customerId, AccountKind kind, Currency currency,
            AccountStatus status, Money balance, Instant openedAt) {
        return new Account(id, customerId, kind, currency, status, balance, openedAt);
    }

    public void freeze() {
        requireCustomer("freeze");
        if (status != AccountStatus.OPEN) {
            throw new InvalidAccountStateException("Only an OPEN account can be frozen, but it is " + status);
        }
        status = AccountStatus.FROZEN;
    }

    public void unfreeze() {
        requireCustomer("unfreeze");
        if (status != AccountStatus.FROZEN) {
            throw new InvalidAccountStateException("Only a FROZEN account can be unfrozen, but it is " + status);
        }
        status = AccountStatus.OPEN;
    }

    public void close() {
        requireCustomer("close");
        if (status == AccountStatus.CLOSED) {
            throw new InvalidAccountStateException("Account is already CLOSED");
        }
        if (!balance.isZero()) {
            throw new InvalidAccountStateException("Cannot close an account with balance " + balance);
        }
        status = AccountStatus.CLOSED;
    }

    /**
     * Applies a signed ledger movement (positive = credit, negative = debit).
     * Enforces: account is OPEN, same currency, and a customer balance never goes below zero (I4).
     */
    public void apply(Money delta) {
        Objects.requireNonNull(delta, "delta");
        if (!delta.currency().equals(currency)) {
            throw new CurrencyMismatchException(currency, delta.currency());
        }
        if (status != AccountStatus.OPEN) {
            throw new InvalidAccountStateException("Account " + id + " is " + status + ", movements are not allowed");
        }
        Money next = balance.plus(delta);
        if (kind == AccountKind.CUSTOMER && next.isNegative()) {
            throw new InsufficientFundsException(id, balance, delta);
        }
        balance = next;
    }

    private void requireCustomer(String action) {
        if (kind != AccountKind.CUSTOMER) {
            throw new InvalidAccountStateException("Cannot " + action + " a " + kind + " account");
        }
    }

    public AccountId id() { return id; }
    public CustomerId customerId() { return customerId; }
    public AccountKind kind() { return kind; }
    public Currency currency() { return currency; }
    public AccountStatus status() { return status; }
    public Money balance() { return balance; }
    public Instant openedAt() { return openedAt; }
}
