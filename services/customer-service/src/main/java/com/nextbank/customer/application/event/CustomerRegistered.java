package com.nextbank.customer.application.event;

import java.time.Instant;
import java.util.UUID;

public record CustomerRegistered(UUID eventId, Instant occurredAt, String correlationId, UUID customerId,
        String fullName, String email) implements CustomerEvent {

    @Override
    public UUID aggregateId() {
        return customerId;
    }
}
