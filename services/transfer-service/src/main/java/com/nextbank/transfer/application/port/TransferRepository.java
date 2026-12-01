package com.nextbank.transfer.application.port;

import com.nextbank.transfer.application.ClaimedTransfer;
import com.nextbank.transfer.application.TransferCursor;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.SagaStep;
import com.nextbank.transfer.domain.Transfer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Outbound port: persistence and the durable work queue of transfers. Every method is a single atomic
 * statement, so it is safe under concurrency and across several service replicas.
 */
public interface TransferRepository {

    /** @return false when a transfer with the same idempotency key already exists (nothing is written) */
    boolean insertIfAbsent(Transfer transfer, Instant firstAttemptAt, String correlationId);

    Optional<Transfer> findById(UUID id);

    /** Idempotency keys are scoped to the initiator: the same key from two users identifies two different transfers. */
    Optional<Transfer> findByIdempotencyKey(UUID initiatedBy, UUID key);

    /**
     * Transfers newest first, strictly after {@code after} (null = from the newest).
     *
     * @param initiatedBy only this user's transfers, or null for everyone's (operators only)
     */
    List<Transfer> findPage(UUID initiatedBy, TransferCursor after, int limit);

    /** Leases up to {@code max} due PENDING transfers. Concurrent callers never receive the same row. */
    List<ClaimedTransfer> claimDue(int max, Instant now, Duration lease);

    /** The three outcome operations succeed only for the current lease holder; false = lease was lost. */
    boolean recordCompleted(UUID id, UUID token, UUID ledgerTransactionId, Instant now);

    boolean recordFailed(UUID id, UUID token, FailureCode code, Instant now);

    /**
     * Moves a saga transfer from one step to the next. Succeeds only for the current lease holder AND only if the
     * transfer is still at {@code from}, so a stale worker can neither skip nor repeat a step.
     *
     * @param pendingFailure the failure to record after the release; required exactly when {@code to} is RELEASE
     */
    boolean advanceStep(UUID id, UUID token, SagaStep from, SagaStep to, FailureCode pendingFailure, Instant now);

    boolean reschedule(UUID id, UUID token, Instant nextAttemptAt, Instant now);
}
