package com.nextbank.account.adapter.in.web;

import com.nextbank.account.domain.EntryDirection;
import com.nextbank.account.domain.JournalType;
import java.time.Instant;
import java.util.UUID;

public record TransactionEntryResponse(UUID entryId, UUID transactionId, UUID reference, JournalType type,
        EntryDirection direction, MoneyDto amount, Instant createdAt) {}
