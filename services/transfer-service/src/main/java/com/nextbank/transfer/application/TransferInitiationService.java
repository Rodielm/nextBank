package com.nextbank.transfer.application;

import com.nextbank.transfer.application.port.TransferRepository;
import com.nextbank.transfer.application.security.Audit;
import com.nextbank.transfer.application.security.Caller;
import com.nextbank.transfer.application.security.ForbiddenException;
import com.nextbank.transfer.application.security.Role;
import com.nextbank.transfer.domain.Money;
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
    private final Money riskReviewThreshold;

    public TransferInitiationService(TransferRepository transfers, Clock clock) {
        this(transfers, clock, null);
    }

    /**
     * @param riskReviewThreshold transfers of at least this amount take the reserve / assess / settle saga
     *        (ADR-0013); null disables the saga. Decided here, once, and stored with the transfer.
     */
    public TransferInitiationService(TransferRepository transfers, Clock clock, Money riskReviewThreshold) {
        this.transfers = transfers;
        this.clock = clock;
        this.riskReviewThreshold = riskReviewThreshold;
    }

    /**
     * Only a customer initiates a transfer, and always as themselves: {@code initiatedBy} is the token subject, never
     * a request field, so nobody can start a transfer in someone else's name. Whether they OWN the source account is
     * decided by the ledger, which holds that data.
     */
    public InitiationResult initiate(Caller caller, UUID idempotencyKey, TransferCommand command) {
        try {
            caller.require(Role.CUSTOMER);
        } catch (ForbiddenException e) {
            Audit.denied(caller, "transfer.initiate", "from=" + command.fromAccountId());
            throw e;
        }
        var now = clock.instant();
        Transfer candidate = Transfer.accept(UUID.randomUUID(), idempotencyKey, caller.subject(),
                command.fromAccountId(), command.toAccountId(), command.amount(), now, needsRiskReview(command.amount()));

        // INSERT ... ON CONFLICT DO NOTHING: concurrent duplicates cannot both win, and nobody sees an exception
        if (transfers.insertIfAbsent(candidate, now, command.correlationId())) {
            Audit.allowed(caller, "transfer.initiate", candidate.id() + " from=" + command.fromAccountId());
            return new InitiationResult(candidate, true);
        }
        // the key is scoped to the initiator: another user's identical key can never reach this row
        Transfer existing = transfers.findByIdempotencyKey(caller.subject(), idempotencyKey)
                .orElseThrow(() -> new IllegalStateException("Idempotency key vanished: " + idempotencyKey));
        if (!existing.sameRequestAs(candidate.fingerprint())) {
            throw new IdempotencyConflictException(idempotencyKey);
        }
        return new InitiationResult(existing, false);
    }

    private boolean needsRiskReview(Money amount) {
        return riskReviewThreshold != null && amount.currency().equals(riskReviewThreshold.currency())
                && amount.compareTo(riskReviewThreshold) >= 0;
    }
}
