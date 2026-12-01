package com.nextbank.transfer.application;

import com.nextbank.transfer.application.event.TransferCompleted;
import com.nextbank.transfer.application.event.TransferFailed;
import com.nextbank.transfer.application.port.EventPublisher;
import com.nextbank.transfer.application.port.TransactionRunner;
import com.nextbank.transfer.application.port.TransferRepository;
import com.nextbank.transfer.domain.FailureCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The only place that makes a transfer terminal, shared by the plain path and the saga.
 *
 * <p>The outcome and its event are ONE transaction: a transfer can never become COMPLETED/FAILED without announcing
 * it, nor announce an outcome that was not recorded. Only the current lease holder gets a true from the
 * compare-and-set, so only it emits the event (no duplicates from a worker that lost its lease).
 */
public class OutcomeRecorder {

    private static final Logger log = LoggerFactory.getLogger(OutcomeRecorder.class);

    private final TransferRepository transfers;
    private final TransactionRunner transactions;
    private final EventPublisher events;
    private final RetryPolicy retryPolicy;
    private final Clock clock;

    public OutcomeRecorder(TransferRepository transfers, TransactionRunner transactions, EventPublisher events,
            RetryPolicy retryPolicy, Clock clock) {
        this.transfers = transfers;
        this.transactions = transactions;
        this.events = events;
        this.retryPolicy = retryPolicy;
        this.clock = clock;
    }

    /** @return false when the lease was lost (the new holder records the identical answer) */
    public boolean completed(ClaimedTransfer claim, UUID ledgerTransactionId) {
        var transfer = claim.transfer();
        Instant now = clock.instant();
        return transactions.inTransaction(() -> {
            boolean ok = transfers.recordCompleted(transfer.id(), claim.token(), ledgerTransactionId, now);
            if (ok) {
                events.publish(new TransferCompleted(UUID.randomUUID(), now, claim.correlationId(), transfer.id(),
                        transfer.initiatedBy(), transfer.fromAccountId(), transfer.toAccountId(), transfer.amount(),
                        ledgerTransactionId));
            }
            return ok;
        });
    }

    /** @return false when the lease was lost */
    public boolean failed(ClaimedTransfer claim, FailureCode code) {
        var transfer = claim.transfer();
        Instant now = clock.instant();
        return transactions.inTransaction(() -> {
            boolean ok = transfers.recordFailed(transfer.id(), claim.token(), code, now);
            if (ok) {
                events.publish(new TransferFailed(UUID.randomUUID(), now, claim.correlationId(), transfer.id(),
                        transfer.initiatedBy(), transfer.fromAccountId(), transfer.toAccountId(), transfer.amount(),
                        code));
            }
            return ok;
        });
    }

    /** No definitive answer: give the lease back and try again later, with backoff and jitter. */
    public void retryLater(ClaimedTransfer claim, String reason) {
        Duration delay = retryPolicy.delayAfter(claim.attempts());
        Instant now = clock.instant();
        transfers.reschedule(claim.transfer().id(), claim.token(), now.plus(delay), now);
        log.warn("No definitive answer for transfer {} (attempt {}): {}. Retrying in {} ms",
                claim.transfer().id(), claim.attempts(), reason, delay.toMillis());
    }
}
