package com.nextbank.transfer.adapter.in.web;

import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.TransferStatus;
import java.time.Instant;
import java.util.UUID;

/** The status resource. {@code failureCode} is present only when FAILED, {@code ledgerTransactionId} only when COMPLETED. */
public record TransferResponse(UUID id, UUID fromAccountId, UUID toAccountId, MoneyDto amount, TransferStatus status,
        FailureCode failureCode, UUID ledgerTransactionId, Instant createdAt, Instant updatedAt) {}
