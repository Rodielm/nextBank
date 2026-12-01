package com.nextbank.account.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Money set aside on a source account for one transfer that is waiting for a decision (ADR-0013).
 * {@code HELD} is the only state that can change: it ends in {@code SETTLED} (the ledger moved the money) or
 * {@code RELEASED} (the money is spendable again), and never leaves either.
 */
public final class FundHold {

    private final UUID transferId;
    private final AccountId accountId;
    private final AccountId toAccountId;
    private final UUID initiatedBy;
    private final Money amount;
    private final Instant createdAt;
    private final Instant expiresAt;
    private HoldStatus status;
    private Instant resolvedAt;

    private FundHold(UUID transferId, AccountId accountId, AccountId toAccountId, UUID initiatedBy, Money amount,
            HoldStatus status, Instant createdAt, Instant expiresAt, Instant resolvedAt) {
        this.transferId = Objects.requireNonNull(transferId, "transferId");
        this.accountId = Objects.requireNonNull(accountId, "accountId");
        this.toAccountId = Objects.requireNonNull(toAccountId, "toAccountId");
        this.initiatedBy = Objects.requireNonNull(initiatedBy, "initiatedBy");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.status = Objects.requireNonNull(status, "status");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        this.resolvedAt = resolvedAt;
        if (!amount.isPositive()) {
            throw new NonPositiveAmountException(amount);
        }
        if (accountId.equals(toAccountId)) {
            throw new SameAccountTransferException(accountId);
        }
        if (!expiresAt.isAfter(createdAt)) {
            throw new InvalidAccountStateException("A hold must expire after it is created");
        }
    }

    public static FundHold place(UUID transferId, AccountId from, AccountId to, UUID initiatedBy, Money amount,
            Instant now, Instant expiresAt) {
        return new FundHold(transferId, from, to, initiatedBy, amount, HoldStatus.HELD, now, expiresAt, null);
    }

    public static FundHold restore(UUID transferId, AccountId from, AccountId to, UUID initiatedBy, Money amount,
            HoldStatus status, Instant createdAt, Instant expiresAt, Instant resolvedAt) {
        return new FundHold(transferId, from, to, initiatedBy, amount, status, createdAt, expiresAt, resolvedAt);
    }

    public boolean isExpired(Instant now) {
        return status == HoldStatus.HELD && !now.isBefore(expiresAt);
    }

    /** True when a repeated reserve request describes exactly this hold. */
    public boolean sameRequest(AccountId from, AccountId to, UUID by, Money money) {
        return accountId.equals(from) && toAccountId.equals(to) && initiatedBy.equals(by) && amount.equals(money);
    }

    public void settle(Instant now) {
        requireHeld("settled");
        status = HoldStatus.SETTLED;
        resolvedAt = now;
    }

    public void release(Instant now) {
        requireHeld("released");
        status = HoldStatus.RELEASED;
        resolvedAt = now;
    }

    private void requireHeld(String action) {
        if (status != HoldStatus.HELD) {
            throw new InvalidAccountStateException("The hold of transfer " + transferId + " is " + status
                    + " and cannot be " + action);
        }
    }

    public UUID transferId() { return transferId; }
    public AccountId accountId() { return accountId; }
    public AccountId toAccountId() { return toAccountId; }
    public UUID initiatedBy() { return initiatedBy; }
    public Money amount() { return amount; }
    public HoldStatus status() { return status; }
    public Instant createdAt() { return createdAt; }
    public Instant expiresAt() { return expiresAt; }
    public Instant resolvedAt() { return resolvedAt; }
}
