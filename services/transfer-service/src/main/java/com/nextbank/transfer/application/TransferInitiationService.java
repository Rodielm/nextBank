package com.nextbank.transfer.application;

import com.nextbank.transfer.application.port.TransferRepository;
import com.nextbank.transfer.domain.Transfer;
import java.time.Clock;
import java.util.UUID;

/**
 * Accepts a transfer request: records it durably and returns immediately. The money moves later, in
 * {@link TransferProcessor}. Exactly one statement writes, so no transaction is needed (TX1 in the design).
 */
public class TransferInitiationService {

    private final TransferRepository transfers;
    private final Clock clock;

    public TransferInitiationService(TransferRepository transfers, Clock clock) {
        this.transfers = transfers;
        this.clock = clock;
    }

    public InitiationResult initiate(UUID idempotencyKey, TransferCommand command) {
        var now = clock.instant();
        Transfer candidate = Transfer.accept(UUID.randomUUID(), idempotencyKey, command.fromAccountId(),
                command.toAccountId(), command.amount(), now);

        // INSERT ... ON CONFLICT DO NOTHING: concurrent duplicates cannot both win, and nobody sees an exception
        if (transfers.insertIfAbsent(candidate, now, command.correlationId())) {
            return new InitiationResult(candidate, true);
        }
        Transfer existing = transfers.findByIdempotencyKey(idempotencyKey)
                .orElseThrow(() -> new IllegalStateException("Idempotency key vanished: " + idempotencyKey));
        if (!existing.sameRequestAs(candidate.fingerprint())) {
            throw new IdempotencyConflictException(idempotencyKey);
        }
        return new InitiationResult(existing, false);
    }
}
