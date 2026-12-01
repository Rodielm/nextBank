package com.nextbank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nextbank.transfer.application.event.TransferEvent;
import com.nextbank.transfer.application.event.TransferFailed;
import com.nextbank.transfer.application.port.EventPublisher;
import com.nextbank.transfer.application.port.HoldClient;
import com.nextbank.transfer.application.port.RiskClient;
import com.nextbank.transfer.application.port.TransactionRunner;
import com.nextbank.transfer.application.port.TransferRepository;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.Money;
import com.nextbank.transfer.domain.SagaStep;
import com.nextbank.transfer.domain.Transfer;
import com.nextbank.transfer.domain.TransferStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Random;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Every branch of the saga, with fakes for the three remote parties. The money itself is tested in account-service. */
class SagaOrchestratorTest {

    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    static final UUID LEDGER_TX = UUID.randomUUID();

    TransferRepository repository = mock(TransferRepository.class);
    HoldClient holds = mock(HoldClient.class);
    RiskClient risk = mock(RiskClient.class);
    EventPublisher events = mock(EventPublisher.class);
    TransactionRunner inline = new TransactionRunner() {
        @Override
        public <T> T inTransaction(Supplier<T> work) {
            return work.get();
        }
    };
    SagaOrchestrator saga;
    UUID token = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        RetryPolicy retry = new RetryPolicy(Duration.ofSeconds(1), Duration.ofMinutes(1), new Random(1));
        saga = new SagaOrchestrator(repository, holds, risk, new OutcomeRecorder(repository, inline, events, retry, clock), clock);
        when(repository.advanceStep(any(), any(), any(), any(), any(), any())).thenReturn(true);
        when(repository.recordCompleted(any(), any(), any(), any())).thenReturn(true);
        when(repository.recordFailed(any(), any(), any(), any())).thenReturn(true);
    }

    private ClaimedTransfer claimAt(SagaStep step, FailureCode pending) {
        Transfer t = Transfer.restore(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "fp", UUID.randomUUID(),
                UUID.randomUUID(), Money.eur("2500.00"), TransferStatus.PENDING, null, null, NOW, NOW, step, pending);
        return new ClaimedTransfer(t, token, 1, "trace-1");
    }

    private ClaimedTransfer claim() {
        return claimAt(SagaStep.RESERVE, null);
    }

    // ------------------------------------------------------------------ the happy path

    @Test
    void reserveThenAssessThenSettleCompletesTheTransferInOrder() {
        var c = claim();
        UUID id = c.transfer().id();
        when(holds.reserve(c.transfer())).thenReturn(new HoldOutcome.Held());
        when(risk.assess(c.transfer())).thenReturn(new RiskOutcome.Approved());
        when(holds.settle(id)).thenReturn(new HoldOutcome.Settled(LEDGER_TX));

        saga.run(c);

        var order = inOrder(holds, risk, repository);
        order.verify(holds).reserve(c.transfer());
        order.verify(repository).advanceStep(eq(id), eq(token), eq(SagaStep.RESERVE), eq(SagaStep.ASSESS), eq(null), any());
        order.verify(risk).assess(c.transfer());
        order.verify(repository).advanceStep(eq(id), eq(token), eq(SagaStep.ASSESS), eq(SagaStep.SETTLE), eq(null), any());
        order.verify(holds).settle(id);
        order.verify(repository).recordCompleted(eq(id), eq(token), eq(LEDGER_TX), any());
        verify(holds, never()).release(any());
    }

    // ------------------------------------------------------------------ refusals are compensated

    @Test
    void aRiskRejectionRecordsTheReasonBeforeReleasingThenFailsWithIt() {
        var c = claim();
        UUID id = c.transfer().id();
        when(holds.reserve(c.transfer())).thenReturn(new HoldOutcome.Held());
        when(risk.assess(c.transfer())).thenReturn(new RiskOutcome.Rejected("AMOUNT_LIMIT_EXCEEDED"));
        when(holds.release(id)).thenReturn(new HoldOutcome.Released());

        saga.run(c);

        var order = inOrder(holds, repository);
        order.verify(repository).advanceStep(eq(id), eq(token), eq(SagaStep.ASSESS), eq(SagaStep.RELEASE),
                eq(FailureCode.RISK_REJECTED), any());
        order.verify(holds).release(id);
        order.verify(repository).recordFailed(eq(id), eq(token), eq(FailureCode.RISK_REJECTED), any());
        verify(holds, never()).settle(any());
        ArgumentCaptor<TransferEvent> event = ArgumentCaptor.forClass(TransferEvent.class);
        verify(events).publish(event.capture());
        assertThat(event.getValue()).isInstanceOf(TransferFailed.class);
    }

    @Test
    void ifTheMoneyCannotBeReservedThereIsNothingToReleaseAndRiskIsNeverAsked() {
        var c = claim();
        when(holds.reserve(c.transfer())).thenReturn(new HoldOutcome.Rejected(FailureCode.INSUFFICIENT_FUNDS));

        saga.run(c);

        verify(repository).recordFailed(eq(c.transfer().id()), eq(token), eq(FailureCode.INSUFFICIENT_FUNDS), any());
        verifyNoInteractions(risk);
        verify(holds, never()).release(any());
    }

    @Test
    void anExpiredHoldAtSettlementIsReleasedAndFailsAsHoldExpired() {
        var c = claimAt(SagaStep.SETTLE, null);
        UUID id = c.transfer().id();
        when(holds.settle(id)).thenReturn(new HoldOutcome.Expired());
        when(holds.release(id)).thenReturn(new HoldOutcome.Released());

        saga.run(c);

        verify(repository).advanceStep(eq(id), eq(token), eq(SagaStep.SETTLE), eq(SagaStep.RELEASE), eq(FailureCode.HOLD_EXPIRED), any());
        verify(repository).recordFailed(eq(id), eq(token), eq(FailureCode.HOLD_EXPIRED), any());
    }

    @Test
    void aSettlementRefusedForABusinessReasonIsCompensatedWithThatReason() {
        var c = claimAt(SagaStep.SETTLE, null);
        UUID id = c.transfer().id();
        when(holds.settle(id)).thenReturn(new HoldOutcome.Rejected(FailureCode.ACCOUNT_NOT_ACTIVE));
        when(holds.release(id)).thenReturn(new HoldOutcome.Released());

        saga.run(c);

        verify(repository).recordFailed(eq(id), eq(token), eq(FailureCode.ACCOUNT_NOT_ACTIVE), any());
    }

    @Test
    void ifTheHoldWasAlreadyReleasedByTheJanitorNothingMovedAndNoReleaseIsNeeded() {
        var c = claimAt(SagaStep.SETTLE, null);
        when(holds.settle(c.transfer().id())).thenReturn(new HoldOutcome.Released());

        saga.run(c);

        verify(repository).recordFailed(eq(c.transfer().id()), eq(token), eq(FailureCode.HOLD_EXPIRED), any());
        verify(holds, never()).release(any());
    }

    // ------------------------------------------------------------------ crashes and uncertainty

    @Test
    void aTransferThatCrashedAfterAssessmentResumesAtSettlementWithoutAskingAgain() {
        var c = claimAt(SagaStep.SETTLE, null);
        when(holds.settle(c.transfer().id())).thenReturn(new HoldOutcome.Settled(LEDGER_TX));

        saga.run(c);

        verifyNoInteractions(risk);
        verify(holds, never()).reserve(any());
        verify(repository).recordCompleted(eq(c.transfer().id()), eq(token), eq(LEDGER_TX), any());
    }

    @Test
    void aTransferThatCrashedWhileReleasingResumesTheReleaseAndKeepsItsDecidedReason() {
        var c = claimAt(SagaStep.RELEASE, FailureCode.RISK_REJECTED);
        when(holds.release(c.transfer().id())).thenReturn(new HoldOutcome.Absent());

        saga.run(c);

        verifyNoInteractions(risk);
        verify(repository).recordFailed(eq(c.transfer().id()), eq(token), eq(FailureCode.RISK_REJECTED), any());
    }

    @Test
    void anUnreachableRiskServiceKeepsTheMoneyHeldAndRetriesLater() {
        var c = claimAt(SagaStep.ASSESS, null);
        when(risk.assess(c.transfer())).thenThrow(new RiskUnavailableException("timeout", null));

        saga.run(c);

        verify(repository).reschedule(eq(c.transfer().id()), eq(token), any(), any());
        verify(repository, never()).recordFailed(any(), any(), any(), any());
        verify(holds, never()).release(any());
        verify(repository, never()).advanceStep(any(), any(), any(), any(), any(), any());
    }

    @Test
    void anUncertainSettlementIsRetriedNeverFailedAndNeverReleased() {
        var c = claimAt(SagaStep.SETTLE, null);
        when(holds.settle(c.transfer().id())).thenThrow(new LedgerUnavailableException("timeout after commit?", null));

        saga.run(c);

        verify(repository).reschedule(eq(c.transfer().id()), eq(token), any(), any());
        verify(holds, never()).release(any());
        verify(repository, never()).recordFailed(any(), any(), any(), any());
        verify(repository, never()).recordCompleted(any(), any(), any(), any());
    }

    @Test
    void anUnexpectedErrorIsTreatedAsUncertainSoItIsRetried() {
        var c = claimAt(SagaStep.ASSESS, null);
        when(risk.assess(c.transfer())).thenThrow(new IllegalStateException("bug"));

        saga.run(c);

        verify(repository).reschedule(eq(c.transfer().id()), eq(token), any(), any());
        verify(repository, never()).recordFailed(any(), any(), any(), any());
    }

    @Test
    void aReleaseThatFindsTheHoldAlreadySettledNeverFailsTheTransferOnTopOfMovedMoney() {
        var c = claimAt(SagaStep.RELEASE, FailureCode.RISK_REJECTED);
        when(holds.release(c.transfer().id())).thenReturn(new HoldOutcome.Rejected(FailureCode.LEDGER_PROTOCOL_ERROR));

        saga.run(c);

        verify(repository, never()).recordFailed(any(), any(), any(), any());
        verify(repository).reschedule(eq(c.transfer().id()), eq(token), any(), any());
    }

    @Test
    void aStaleWorkerThatLostItsLeaseStopsAtOnceWithoutTouchingTheNextSteps() {
        var c = claim();
        when(holds.reserve(c.transfer())).thenReturn(new HoldOutcome.Held());
        when(repository.advanceStep(any(), any(), any(), any(), any(), any())).thenReturn(false);

        saga.run(c);

        verifyNoInteractions(risk);
        verify(holds, never()).settle(any());
        verify(repository, never()).recordFailed(any(), any(), any(), any());
        verify(repository, never()).recordCompleted(any(), any(), any(), any());
    }

    @Test
    void ifReservingFindsTheMoneyAlreadyMovedTheTransferIsCompletedWithThatTransaction() {
        var c = claim();
        when(holds.reserve(c.transfer())).thenReturn(new HoldOutcome.Settled(LEDGER_TX));

        saga.run(c);

        verify(repository).recordCompleted(eq(c.transfer().id()), eq(token), eq(LEDGER_TX), any());
        verifyNoInteractions(risk);
    }
}
