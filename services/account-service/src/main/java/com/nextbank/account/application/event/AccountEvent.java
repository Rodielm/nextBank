package com.nextbank.account.application.event;

import java.time.Instant;
import java.util.UUID;

/** Facts this context announces to the others. Immutable; serialised by the messaging adapter. */
public sealed interface AccountEvent permits AccountOpened {

    UUID eventId();

    Instant occurredAt();

    /** Trace id of the originating request, if any. */
    String correlationId();

    UUID aggregateId();
}
