package com.nextbank.transfer.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;

import com.nextbank.transfer.application.event.TransferCompleted;
import com.nextbank.transfer.application.event.TransferEvent;
import com.nextbank.transfer.application.event.TransferFailed;
import com.nextbank.transfer.application.port.EventPublisher;
import com.nextbank.transfer.application.port.LedgerClient;
import com.nextbank.transfer.application.port.TransactionRunner;
import com.nextbank.transfer.application.port.TransferRepository;
import com.nextbank.transfer.domain.FailureCode;
import com.nextbank.transfer.domain.Money;
import com.nextbank.transfer.domain.Transfer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TransferProcessorTest {

    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    TransferRepository repository = mock(TransferRepository.class);
    LedgerClient ledger = mock(LedgerClient.class);
    EventPublisher events = mock(EventPublisher.class);
    TransactionRunner inline = new TransactionRunner() {
        @Override
        public <T> T inTransaction(Supplier<T> work) {
            return work.get();
        }
    };
    TransferProcessor processor;
    ClaimedTransfer claim;

    @BeforeEach
    void setUp() {
        RetryPolicy retry = new RetryPolicy(Duration.ofSeconds(1), Duration.ofSeconds(60), new Random(3));
        processor = new TransferProcessor(repository, ledger, inline, events, retry, Clock.fixed(NOW, ZoneOffset.UTC), 10,
                Duration.ofSeconds(30));
        Transfer t = Transfer.accept(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Money.eur("5.00"), NOW);
        claim = new ClaimedTransfer(t, UUID.randomUUID(), 3, "trace-7");
        when(repository.claimDue(10, NOW, Duration.ofSeconds(30))).thenReturn(List.of(claim));
    }

    @Test
    void recordsCompletionWhenTheLedgerExecuted() {
        UUID tx = UUID.randomUUID();
        when(ledger.execute(claim.transfer())).thenReturn(new LedgerOutcome.Executed(tx));
        when(repository.recordCompleted(claim.transfer().id(), claim.token(), tx, NOW)).thenReturn(true);

        assertThat(processor.processDue()).isEqualTo(1);

        verify(repository).recordCompleted(claim.transfer().id(), claim.token(), tx, NOW);
        verify(repository, never()).reschedule(any(), any(), any(), any());
        ArgumentCaptor<TransferEvent> event = ArgumentCaptor.forClass(TransferEvent.class);
        verify(events).publish(event.capture());
        assertThat(event.getValue()).isInstanceOfSatisfying(TransferCompleted.class, e -> {
            assertThat(e.transferId()).isEqualTo(claim.transfer().id());
            assertThat(e.ledgerTransactionId()).isEqualTo(tx);
            assertThat(e.amount()).isEqualTo(Money.eur("5.00"));
            assertThat(e.correlationId()).isEqualTo("trace-7");
        });
    }

    @Test
    void recordsFailureOnlyForADefinitiveRefusal() {
        when(ledger.execute(claim.transfer())).thenReturn(new LedgerOutcome.Rejected(FailureCode.INSUFFICIENT_FUNDS));
        when(repository.recordFailed(claim.transfer().id(), claim.token(), FailureCode.INSUFFICIENT_FUNDS, NOW)).thenReturn(true);
        processor.processDue();
        verify(repository).recordFailed(claim.transfer().id(), claim.token(), FailureCode.INSUFFICIENT_FUNDS, NOW);
        verify(repository, never()).recordCompleted(any(), any(), any(), any());
        ArgumentCaptor<TransferEvent> event = ArgumentCaptor.forClass(TransferEvent.class);
        verify(events).publish(event.capture());
        assertThat(event.getValue()).isInstanceOfSatisfying(TransferFailed.class,
                e -> assertThat(e.failureCode()).isEqualTo(FailureCode.INSUFFICIENT_FUNDS));
    }

    @Test
    void anUnknownOutcomeNeverFailsTheTransferItIsRetried() {
        when(ledger.execute(claim.transfer())).thenThrow(new LedgerUnavailableException("timeout", null));

        processor.processDue();

        ArgumentCaptor<Instant> next = ArgumentCaptor.forClass(Instant.class);
        verify(repository).reschedule(eq(claim.transfer().id()), eq(claim.token()), next.capture(), eq(NOW));
        // attempt 3 => ceiling 4s: the retry lies within [now, now + 4s]
        assertThat(next.getValue()).isBetween(NOW, NOW.plusSeconds(4));
        verify(repository, never()).recordFailed(any(), any(), any(), any());
        verify(repository, never()).recordCompleted(any(), any(), any(), any());
        verify(events, never()).publish(any()); // an unknown outcome is not announced
    }

    @Test
    void anUnexpectedErrorIsTreatedAsUnknownAndRetriedToo() {
        when(ledger.execute(claim.transfer())).thenThrow(new IllegalStateException("bug"));
        processor.processDue();
        verify(repository).reschedule(eq(claim.transfer().id()), eq(claim.token()), any(), eq(NOW));
        verify(repository, never()).recordFailed(any(), any(), any(), any());
    }

    @Test
    void losingTheLeaseIsNotAnError() {
        UUID tx = UUID.randomUUID();
        when(ledger.execute(claim.transfer())).thenReturn(new LedgerOutcome.Executed(tx));
        when(repository.recordCompleted(any(), any(), any(), any())).thenReturn(false);
        processor.processDue(); // must simply return; the new lease holder will record the identical answer
        verify(events, never()).publish(any()); // and only the holder announces, so there is no duplicate event
    }

    @Test
    void oneTransferFailingToBeRecordedDoesNotStarveTheRestOfTheBatch() {
        Transfer other = Transfer.accept(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Money.eur("7.00"), NOW);
        ClaimedTransfer second = new ClaimedTransfer(other, UUID.randomUUID(), 1, null);
        when(repository.claimDue(10, NOW, Duration.ofSeconds(30))).thenReturn(List.of(claim, second));
        UUID tx = UUID.randomUUID();
        when(ledger.execute(claim.transfer())).thenReturn(new LedgerOutcome.Executed(tx));
        when(ledger.execute(other)).thenReturn(new LedgerOutcome.Executed(tx));
        when(repository.recordCompleted(claim.transfer().id(), claim.token(), tx, NOW))
                .thenThrow(new IllegalStateException("database unavailable"));
        when(repository.recordCompleted(other.id(), second.token(), tx, NOW)).thenReturn(true);

        assertThat(processor.processDue()).isEqualTo(2);

        verify(repository).recordCompleted(other.id(), second.token(), tx, NOW); // the second one still got processed
    }

    @Test
    void doesNothingWhenNothingIsDue() {
        when(repository.claimDue(10, NOW, Duration.ofSeconds(30))).thenReturn(List.of());
        assertThat(processor.processDue()).isZero();
        verifyNoMoreInteractions(ledger);
    }
}
