package com.nextbank.customer.application.outbox;

import java.util.UUID;

/** An outbox row leased to the relay. Only the holder of {@code token} may mark it published. */
public record OutboxMessage(UUID id, String eventType, String payload, String correlationId, UUID token, int attempts) {}
