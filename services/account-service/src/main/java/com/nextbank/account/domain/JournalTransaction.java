package com.nextbank.account.domain;

import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A balanced group of ledger entries (double entry). Invariants I5/I8: at least two entries, one currency,
 * and the signed amounts sum to exactly zero - money is neither created nor destroyed.
 * {@code reference} is the business idempotency key (e.g. a transfer id): it is unique across the ledger.
 */
public record JournalTransaction(UUID id, UUID reference, JournalType type, Currency currency, Instant createdAt,
        List<LedgerEntry> entries) {

    public JournalTransaction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(createdAt, "createdAt");
        entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
        if (entries.size() < 2) {
            throw new InvalidJournalException("A journal transaction needs at least two entries");
        }
        Money total = Money.zero(currency);
        for (LedgerEntry entry : entries) {
            if (!entry.amount().currency().equals(currency)) {
                throw new InvalidJournalException("Entry currency " + entry.amount().currency()
                        + " differs from journal currency " + currency);
            }
            total = total.plus(entry.amount());
        }
        if (!total.isZero()) {
            throw new InvalidJournalException("Journal transaction is unbalanced, sum = " + total);
        }
    }

    public static JournalTransaction of(UUID reference, JournalType type, Currency currency, Instant now,
            List<LedgerEntry> entries) {
        return new JournalTransaction(UUID.randomUUID(), reference, type, currency, now, entries);
    }
}
