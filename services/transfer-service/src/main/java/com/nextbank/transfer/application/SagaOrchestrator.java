package com.nextbank.transfer.application;

import com.nextbank.transfer.application.port.HoldClient;
import com.nextbank.transfer.application.port.RiskClient;
import com.nextbank.transfer.application.port.TransferRepository;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.SagaStep;
import com.nextbank.transfer.domain.Transfer;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Drives one risk-reviewed transfer through reserve → assess → settle, or → release on any refusal (ADR-0013).
 *
 * <p>Durable and restartable: the current step is a column of the transfer row, advanced by a compare-and-set that
 * only the lease holder can win. A crash at any point resumes from the last recorded step, and because every remote
 * command is idempotent by transfer id the step that was in flight is simply repeated. No database transaction is
 * held while a remote service is called.
 *
 * <p>The decision of WHY a transfer failed is recorded before the compensation runs ({@code pendingFailure}), so the
 * answer given to the customer does not depend on which worker finishes the release, or when.
 */
public class SagaOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(SagaOrchestrator.class);

    private final TransferRepository transfers;
    private final HoldClient holds;
    private final RiskClient risk;
    private final OutcomeRecorder recorder;
    private final Clock clock;

    public SagaOrchestrator(TransferRepository transfers, HoldClient holds, RiskClient risk, OutcomeRecorder recorder,
            Clock clock) {
        this.transfers = transfers;
        this.holds = holds;
        this.risk = risk;
        this.recorder = recorder;
        this.clock = clock;
    }

    public void run(ClaimedTransfer claim) {
        Transfer transfer = claim.transfer();
        SagaStep step = transfer.sagaStep();
        FailureCode pending = transfer.pendingFailure();
        try {
            while (true) {
                switch (step) {
                    case RESERVE -> {
                        switch (holds.reserve(transfer)) {
                            case HoldOutcome.Held h -> {
                                if (!advance(claim, SagaStep.RESERVE, SagaStep.ASSESS, null)) return;
                                step = SagaStep.ASSESS;
                            }
                            case HoldOutcome.Settled s -> {
                                finish(recorder.completed(claim, s.ledgerTransactionId()), claim);
                                return;
                            }
                            case HoldOutcome.Rejected r -> { // nothing was reserved, so there is nothing to release
                                finish(recorder.failed(claim, r.code()), claim);
                                return;
                            }
                            // our own hold is already released/expired/absent: the funds are not ours any more
                            case HoldOutcome.Released r -> { finish(recorder.failed(claim, FailureCode.HOLD_EXPIRED), claim); return; }
                            case HoldOutcome.Expired e -> { finish(recorder.failed(claim, FailureCode.HOLD_EXPIRED), claim); return; }
                            case HoldOutcome.Absent a -> throw new DependencyUnavailableException("the ledger lost a hold it had just created", null);
                        }
                    }
                    case ASSESS -> {
                        switch (risk.assess(transfer)) {
                            case RiskOutcome.Approved a -> {
                                if (!advance(claim, SagaStep.ASSESS, SagaStep.SETTLE, null)) return;
                                step = SagaStep.SETTLE;
                            }
                            case RiskOutcome.Rejected r -> {
                                log.info("Risk rejected transfer {}: {}", transfer.id(), r.reason());
                                if (!advance(claim, SagaStep.ASSESS, SagaStep.RELEASE, FailureCode.RISK_REJECTED)) return;
                                step = SagaStep.RELEASE;
                                pending = FailureCode.RISK_REJECTED;
                            }
                        }
                    }
                    case SETTLE -> {
                        switch (holds.settle(transfer.id())) {
                            case HoldOutcome.Settled s -> {
                                finish(recorder.completed(claim, s.ledgerTransactionId()), claim);
                                return;
                            }
                            case HoldOutcome.Expired e -> {
                                if (!advance(claim, SagaStep.SETTLE, SagaStep.RELEASE, FailureCode.HOLD_EXPIRED)) return;
                                step = SagaStep.RELEASE;
                                pending = FailureCode.HOLD_EXPIRED;
                            }
                            case HoldOutcome.Rejected r -> { // e.g. the destination was frozen meanwhile
                                if (!advance(claim, SagaStep.SETTLE, SagaStep.RELEASE, r.code())) return;
                                step = SagaStep.RELEASE;
                                pending = r.code();
                            }
                            // the hold was released by the janitor (or an operator): no money moved, none is held
                            case HoldOutcome.Released r -> { finish(recorder.failed(claim, FailureCode.HOLD_EXPIRED), claim); return; }
                            case HoldOutcome.Absent a -> { finish(recorder.failed(claim, FailureCode.LEDGER_PROTOCOL_ERROR), claim); return; }
                            case HoldOutcome.Held h -> throw new DependencyUnavailableException("settle answered 'held'", null);
                        }
                    }
                    case RELEASE -> {
                        switch (holds.release(transfer.id())) {
                            case HoldOutcome.Released r -> {
                                finish(recorder.failed(claim, pending), claim);
                                return;
                            }
                            case HoldOutcome.Absent a -> { // never held, or already given back: the money is free either way
                                finish(recorder.failed(claim, pending), claim);
                                return;
                            }
                            // The hold was SETTLED: money moved although we decided to fail. Never fail the transfer
                            // on top of that; keep retrying (and shouting) until an operator reconciles it.
                            default -> throw new DependencyUnavailableException(
                                    "RECONCILE: transfer " + transfer.id() + " is being released but the hold is not releasable", null);
                        }
                    }
                }
            }
        } catch (DependencyUnavailableException e) {
            recorder.retryLater(claim, e.getMessage());
        } catch (RuntimeException e) {
            log.error("Unexpected error in the saga of transfer {}", transfer.id(), e);
            recorder.retryLater(claim, "unexpected " + e.getClass().getSimpleName());
        }
    }

    private boolean advance(ClaimedTransfer claim, SagaStep from, SagaStep to, FailureCode pendingFailure) {
        boolean ok = transfers.advanceStep(claim.transfer().id(), claim.token(), from, to, pendingFailure, clock.instant());
        if (!ok) {
            log.warn("Lease lost for transfer {} while moving {} -> {}; the new holder continues", claim.transfer().id(), from, to);
        }
        return ok;
    }

    private static void finish(boolean recorded, ClaimedTransfer claim) {
        if (recorded) {
            log.info("Transfer {} finished (saga)", claim.transfer().id());
        } else {
            log.warn("Lease lost for transfer {}; leaving the outcome to the new holder", claim.transfer().id());
        }
    }
}
