package com.nextbank.account.adapter.in.web;

import com.nextbank.account.domain.JournalType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record JournalResponse(UUID transactionId, UUID reference, JournalType type, Instant createdAt,
        List<EntryResponse> entries) {}
