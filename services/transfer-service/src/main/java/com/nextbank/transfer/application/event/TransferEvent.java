package com.nextbank.transfer.application.event;

import java.time.Instant;
import java.util.UUID;

/** Facts this context announces. Only definitive outcomes are announced; PENDING is internal. */
public sealed interface TransferEvent permits TransferCompleted, TransferFailed {

    UUID eventId();

    Instant occurredAt();

    String correlationId();

    UUID aggregateId();
}
