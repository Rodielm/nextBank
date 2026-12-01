package com.nextbank.transfer.application.event;

import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.Money;
import java.time.Instant;
import java.util.UUID;

public record TransferFailed(UUID eventId, Instant occurredAt, String correlationId, UUID transferId,
        UUID initiatedBy, UUID fromAccountId, UUID toAccountId, Money amount, FailureCode failureCode) implements TransferEvent {

    @Override
    public UUID aggregateId() {
        return transferId;
    }
}
