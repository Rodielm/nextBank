package com.nextbank.customer.application.event;

import java.time.Instant;
import java.util.UUID;

/** An operator lifted the block. A consumer applies the event with the newest {@code occurredAt}. */
public record CustomerUnblocked(UUID eventId, Instant occurredAt, String correlationId, UUID customerId)
        implements CustomerEvent {

    @Override
    public UUID aggregateId() {
        return customerId;
    }
}
