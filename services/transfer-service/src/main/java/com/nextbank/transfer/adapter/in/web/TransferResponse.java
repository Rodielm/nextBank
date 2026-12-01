package com.nextbank.transfer.adapter.in.web;

import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.SagaStep;
import com.nextbank.transfer.domain.TransferStatus;
import java.time.Instant;
import java.util.UUID;

/** The status resource. {@code failureCode} is present only when FAILED, {@code ledgerTransactionId} only when COMPLETED.
 * {@code stage} is present only while a risk-reviewed transfer is PENDING (RESERVE, ASSESS, SETTLE, RELEASE). */
public record TransferResponse(UUID id, UUID fromAccountId, UUID toAccountId, MoneyDto amount, TransferStatus status,
        FailureCode failureCode, UUID ledgerTransactionId, Instant createdAt, Instant updatedAt,
        SagaStep stage) {}
