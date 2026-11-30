package com.nextbank.account.application;

import com.nextbank.account.domain.JournalType;
import com.nextbank.account.domain.Money;
import java.time.Instant;
import java.util.UUID;

/** Read model: one ledger line of an account together with the journal transaction it belongs to. */
public record EntryView(UUID entryId, UUID transactionId, UUID reference, JournalType type, Money amount,
        Instant createdAt) {}
