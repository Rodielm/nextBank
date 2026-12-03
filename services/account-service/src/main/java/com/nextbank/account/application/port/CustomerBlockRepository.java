package com.nextbank.account.application.port;

import java.time.Instant;
import java.util.UUID;

/** Outbound port: this context's local copy of "is the customer blocked", fed by events. */
public interface CustomerBlockRepository {

    boolean isBlocked(UUID customerId);

    /**
     * Records the state announced by an event, but only if the event is NEWER than what is stored.
     *
     * @return true if the stored state changed hands (the event was applied), false if it was stale or a duplicate
     */
    boolean record(UUID customerId, boolean blocked, Instant occurredAt, Instant now);
}
