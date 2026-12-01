package com.nextbank.notification.application.port;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Local projection of customers' email addresses, learned from the customer events (no calls to that service). */
public interface ContactRepository {

    /**
     * Records the address unless a NEWER one is already known. Events are unordered, so the latest
     * {@code occurredAt} wins, not the last one to arrive.
     */
    void upsertIfNewer(UUID customerId, String email, Instant occurredAt, Instant learnedAt);

    Optional<String> findEmail(UUID customerId);
}
