package com.nextbank.customer.application.event;

import java.time.Instant;
import java.util.UUID;

/** An operator blocked the customer. Other contexts stop letting them send money or open accounts. */
public record CustomerBlocked(UUID eventId, Instant occurredAt, String correlationId, UUID customerId)
        implements CustomerEvent {

    @Override
    public UUID aggregateId() {
        return customerId;
    }
}
