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
    private Money reserved;

    private Account(AccountId id, CustomerId customerId, AccountKind kind, Currency currency,
            AccountStatus status, Money balance, Money reserved, Instant openedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.currency = Objects.requireNonNull(currency, "currency");
        this.status = Objects.requireNonNull(status, "status");
        this.balance = Objects.requireNonNull(balance, "balance");
        this.reserved = Objects.requireNonNull(reserved, "reserved");
        this.openedAt = Objects.requireNonNull(openedAt, "openedAt");
        this.customerId = customerId;
        if ((kind == AccountKind.CUSTOMER) != (customerId != null)) {
            throw new InvalidAccountStateException("Only CUSTOMER accounts have an owner");
        }
        if (!balance.currency().equals(currency)) {
            throw new CurrencyMismatchException(balance.currency(), currency);
        }
        if (!reserved.currency().equals(currency)) {
            throw new CurrencyMismatchException(reserved.currency(), currency);
        }
        if (reserved.isNegative() || (kind == AccountKind.CUSTOMER && reserved.amount().compareTo(balance.amount()) > 0)) {
            throw new InvalidAccountStateException("Reserved funds must be between zero and the balance");
        }
    }

    public static Account open(AccountId id, CustomerId customerId, Currency currency, Instant now) {
        Objects.requireNonNull(customerId, "customerId");
        return new Account(id, customerId, AccountKind.CUSTOMER, currency, AccountStatus.OPEN,
                Money.zero(currency), Money.zero(currency), now);
    }

    public static Account funding(AccountId id, Currency currency, Instant now) {
        return new Account(id, null, AccountKind.FUNDING, currency, AccountStatus.OPEN, Money.zero(currency), Money.zero(currency), now);
    }

    /** Rebuilds an aggregate from persisted state, without re-running business transitions. */
    public static Account restore(AccountId id, CustomerId customerId, AccountKind kind, Currency currency,
            AccountStatus status, Money balance, Money reserved, Instant openedAt) {
        return new Account(id, customerId, kind, currency, status, balance, reserved, openedAt);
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
        // A debit may not eat into money that is on hold: only the AVAILABLE balance can be spent.
        if (kind == AccountKind.CUSTOMER && next.amount().compareTo(reserved.amount()) < 0) {
            throw new InsufficientFundsException(id, available(), delta);
        }
        balance = next;
    }

    /** Sets money aside for a pending transfer. Needs an OPEN account and enough AVAILABLE funds. */
    public void reserve(Money amount) {
        requireCustomer("reserve funds on");
        requirePositive(amount);
        if (status != AccountStatus.OPEN) {
            throw new InvalidAccountStateException("Account " + id + " is " + status + ", funds cannot be reserved");
        }
        if (amount.amount().compareTo(available().amount()) > 0) {
            throw new InsufficientFundsException(id, available(), amount);
        }
        reserved = reserved.plus(amount);
    }

    /** Gives back money that was set aside. Allowed in any status: a hold must always be releasable. */
    public void release(Money amount) {
        requireCustomer("release funds on");
        requirePositive(amount);
        if (amount.amount().compareTo(reserved.amount()) > 0) {
            throw new InvalidAccountStateException("Cannot release " + amount + ": only " + reserved + " is reserved");
        }
        reserved = reserved.minus(amount);
    }

    private void requirePositive(Money amount) {
        Objects.requireNonNull(amount, "amount");
        if (!amount.currency().equals(currency)) {
            throw new CurrencyMismatchException(currency, amount.currency());
        }
        if (!amount.isPositive()) {
            throw new NonPositiveAmountException(amount);
        }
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
    public Money reserved() { return reserved; }
    /** What can still be spent: balance minus the funds on hold. */
    public Money available() { return balance.minus(reserved); }
    public Instant openedAt() { return openedAt; }
}
