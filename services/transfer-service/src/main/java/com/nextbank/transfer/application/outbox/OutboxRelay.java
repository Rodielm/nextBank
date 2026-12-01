package com.nextbank.transfer.application.outbox;

import com.nextbank.transfer.application.RetryPolicy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Forwards committed outbox rows to the broker.
 *
 * <p>Delivery guarantee: AT LEAST ONCE. The row is marked published only after the broker confirmed it, so a
 * crash in between re-publishes it; consumers de-duplicate on {@code eventId}. Ordering is best effort only
 * (oldest first per round, but retries and replicas interleave): consumers must not rely on order.
 *
 * <p>A broker outage is not an error to escalate: rows simply stay unpublished and are retried with backoff.
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxStore store;
    private final MessagePublisher publisher;
    private final RetryPolicy retryPolicy;
    private final Clock clock;
    private final int batchSize;
    private final Duration lease;

    public OutboxRelay(OutboxStore store, MessagePublisher publisher, RetryPolicy retryPolicy, Clock clock,
            int batchSize, Duration lease) {
        this.store = store;
        this.publisher = publisher;
        this.retryPolicy = retryPolicy;
        this.clock = clock;
        this.batchSize = batchSize;
        this.lease = lease;
    }

    /** @return how many rows were claimed in this round */
    public int relayDue() {
        List<OutboxMessage> claimed = store.claimDue(batchSize, clock.instant(), lease);
        claimed.forEach(this::relay);
        return claimed.size();
    }

    private void relay(OutboxMessage message) {
        if (message.correlationId() != null) {
            MDC.put("correlationId", message.correlationId());
        }
        try {
            publisher.publish(message);
            Instant now = clock.instant();
            if (!store.markPublished(message.id(), message.token(), now)) {
                log.warn("Lease lost for outbox event {}; another relay will confirm it", message.id());
            }
        } catch (RuntimeException e) {
            Duration delay = retryPolicy.delayAfter(message.attempts());
            Instant now = clock.instant();
            store.reschedule(message.id(), message.token(), now.plus(delay), now);
            log.warn("Could not publish outbox event {} (attempt {}): {}. Retrying in {} ms", message.id(),
                    message.attempts(), e.getMessage(), delay.toMillis());
        } finally {
            MDC.remove("correlationId");
        }
    }
}
