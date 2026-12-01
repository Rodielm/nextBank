package com.nextbank.transfer.application.port;

import com.nextbank.transfer.application.ClaimedTransfer;
import com.nextbank.transfer.domain.FailureCode;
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

    /** Leases up to {@code max} due PENDING transfers. Concurrent callers never receive the same row. */
    List<ClaimedTransfer> claimDue(int max, Instant now, Duration lease);

    /** The three outcome operations succeed only for the current lease holder; false = lease was lost. */
    boolean recordCompleted(UUID id, UUID token, UUID ledgerTransactionId, Instant now);

    boolean recordFailed(UUID id, UUID token, FailureCode code, Instant now);

    boolean reschedule(UUID id, UUID token, Instant nextAttemptAt, Instant now);
}
