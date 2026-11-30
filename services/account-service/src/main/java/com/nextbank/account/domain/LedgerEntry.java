package com.nextbank.account.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * One immutable line of the ledger. The amount is signed from the account holder's point of view:
 * positive = CREDIT (money in), negative = DEBIT (money out). Zero is not a valid entry.
 */
public record LedgerEntry(UUID id, AccountId accountId, Money amount) {

    public LedgerEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(amount, "amount");
        if (amount.isZero()) {
            throw new InvalidJournalException("A ledger entry cannot be zero");
        }
    }

    public static LedgerEntry of(AccountId accountId, Money signedAmount) {
        return new LedgerEntry(UUID.randomUUID(), accountId, signedAmount);
    }

    public EntryDirection direction() {
        return amount.isPositive() ? EntryDirection.CREDIT : EntryDirection.DEBIT;
    }
}
