package com.nextbank.customer.application.outbox;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Outbound port: the unpublished rows of the outbox. Every method is one atomic statement. */
public interface OutboxStore {

    /** Leases up to {@code max} unpublished rows that are due, oldest first. Concurrent callers get disjoint rows. */
    List<OutboxMessage> claimDue(int max, Instant now, Duration lease);

    /** @return false when the lease was lost (the row now belongs to another relay) */
    boolean markPublished(UUID id, UUID token, Instant now);

    boolean reschedule(UUID id, UUID token, Instant nextAttemptAt, Instant now);
}
