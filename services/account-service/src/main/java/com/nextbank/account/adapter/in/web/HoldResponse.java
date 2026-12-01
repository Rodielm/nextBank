package com.nextbank.account.adapter.in.web;

import com.nextbank.account.domain.HoldStatus;
import java.time.Instant;
import java.util.UUID;

public record HoldResponse(UUID transferId, UUID fromAccountId, UUID toAccountId, MoneyDto amount, HoldStatus status,
        Instant createdAt, Instant expiresAt, Instant resolvedAt, UUID ledgerTransactionId) {}
