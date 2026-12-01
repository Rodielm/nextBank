package com.nextbank.customer.application.event;

import java.time.Instant;
import java.util.UUID;

/** Carries the new address in full (state, not delta), so a consumer that missed an earlier event still converges. */
public record CustomerEmailChanged(UUID eventId, Instant occurredAt, String correlationId, UUID customerId,
        String fullName, String email) implements CustomerEvent {

    @Override
    public UUID aggregateId() {
        return customerId;
    }
}
