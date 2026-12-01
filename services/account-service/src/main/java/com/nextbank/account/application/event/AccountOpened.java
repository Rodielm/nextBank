package com.nextbank.account.application.event;

import java.time.Instant;
import java.util.UUID;

public record AccountOpened(UUID eventId, Instant occurredAt, String correlationId, UUID accountId, UUID customerId,
        String currency) implements AccountEvent {

    @Override
    public UUID aggregateId() {
        return accountId;
    }
}
