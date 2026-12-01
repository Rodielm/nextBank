package com.nextbank.transfer.application;

import com.nextbank.transfer.application.event.TransferCompleted;
import com.nextbank.transfer.application.event.TransferFailed;
import com.nextbank.transfer.application.port.EventPublisher;
import com.nextbank.transfer.application.port.LedgerClient;
import com.nextbank.transfer.application.port.TransactionRunner;
import com.nextbank.transfer.application.port.TransferRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Drives PENDING transfers to a terminal state. This is both the normal execution path and the crash
 * recovery path: a transfer whose worker died is simply claimed again once its lease expires, and the
 * idempotent ledger call returns the original result instead of moving money twice.
 *
 * <p>No database transaction is held while calling the ledger (a slow HTTP call must not pin a connection).
 * Each step is one atomic statement guarded by the lease token.
 */
public class TransferProcessor {

    private static final Logger log = LoggerFactory.getLogger(TransferProcessor.class);

    private final TransferRepository transfers;
    private final LedgerClient ledger;
    private final TransactionRunner transactions;
    private final EventPublisher events;
    private final RetryPolicy retryPolicy;
    private final Clock clock;
    private final int batchSize;
    private final Duration lease;
    private final OutcomeRecorder recorder;
    private final SagaOrchestrator saga;

    public TransferProcessor(TransferRepository transfers, LedgerClient ledger, TransactionRunner transactions,
            EventPublisher events, RetryPolicy retryPolicy, Clock clock, int batchSize, Duration lease) {
        this(transfers, ledger, transactions, events, retryPolicy, clock, batchSize, lease, null);
    }

    /** @param saga drives risk-reviewed transfers; null when none can exist (they are then refused loudly) */
    public TransferProcessor(TransferRepository transfers, LedgerClient ledger, TransactionRunner transactions,
            EventPublisher events, RetryPolicy retryPolicy, Clock clock, int batchSize, Duration lease,
            SagaOrchestrator saga) {
        this.saga = saga;
        this.recorder = new OutcomeRecorder(transfers, transactions, events, retryPolicy, clock);
        this.transfers = transfers;
        this.ledger = ledger;
        this.transactions = transactions;
        this.events = events;
        this.retryPolicy = retryPolicy;
        this.clock = clock;
        this.batchSize = batchSize;
        this.lease = lease;
    }

    /** @return how many transfers were claimed in this round */
    public int processDue() {
        List<ClaimedTransfer> claimed = transfers.claimDue(batchSize, clock.instant(), lease);
        for (ClaimedTransfer claim : claimed) {
            try {
                process(claim);
            } catch (RuntimeException e) {
                // e.g. the database refused to record the outcome. This transfer keeps its lease and is claimed
                // again when it expires; the others in the batch must not be starved by it.
                log.error("Could not finish transfer {}; it will be retried after its lease expires",
                        claim.transfer().id(), e);
            }
        }
        return claimed.size();
    }

    void process(ClaimedTransfer claim) {
        var transfer = claim.transfer();
        MDC.put("transferId", transfer.id().toString());
        if (claim.correlationId() != null) {
            MDC.put("correlationId", claim.correlationId()); // continue the originating request's trace
        }
        try {
            if (transfer.isRiskReviewed()) {
                if (saga == null) {
                    throw new IllegalStateException("Transfer " + transfer.id() + " needs the saga, which is not configured");
                }
                saga.run(claim);
                return;
            }
            LedgerOutcome outcome;
            try {
                outcome = ledger.execute(transfer);
            } catch (LedgerUnavailableException e) {
                retryLater(claim, e.getMessage());
                return;
            } catch (RuntimeException e) {
                // Unknown failure: still safe to retry, the ledger command is idempotent.
                log.error("Unexpected error calling the ledger for transfer {}", transfer.id(), e);
                retryLater(claim, "unexpected " + e.getClass().getSimpleName());
                return;
            }
            boolean recorded = switch (outcome) {
                case LedgerOutcome.Executed e -> recorder.completed(claim, e.ledgerTransactionId());
                case LedgerOutcome.Rejected r -> recorder.failed(claim, r.code());
            };
            if (recorded) {
                log.info("Transfer {} finished: {}", transfer.id(), outcome);
            } else {
                // Another worker took over after our lease expired; it will record the (identical) answer.
                log.warn("Lease lost for transfer {}; leaving the outcome to the new holder", transfer.id());
            }
        } finally {
            MDC.remove("transferId");
            MDC.remove("correlationId");
        }
    }

    private void retryLater(ClaimedTransfer claim, String reason) {
        recorder.retryLater(claim, reason);
    }
}
