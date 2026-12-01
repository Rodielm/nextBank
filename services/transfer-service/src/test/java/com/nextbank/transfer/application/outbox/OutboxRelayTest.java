package com.nextbank.transfer.application.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nextbank.transfer.application.RetryPolicy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OutboxRelayTest {

    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    OutboxStore store = mock(OutboxStore.class);
    MessagePublisher publisher = mock(MessagePublisher.class);
    OutboxRelay relay;
    OutboxMessage message = new OutboxMessage(UUID.randomUUID(), "TransferCompleted", "{}", "trace-1", UUID.randomUUID(), 2);

    @BeforeEach
    void setUp() {
        relay = new OutboxRelay(store, publisher, new RetryPolicy(Duration.ofSeconds(1), Duration.ofSeconds(30), new Random(5)),
                Clock.fixed(NOW, ZoneOffset.UTC), 10, Duration.ofSeconds(30));
        when(store.claimDue(10, NOW, Duration.ofSeconds(30))).thenReturn(List.of(message));
    }

    @Test
    void marksAMessagePublishedOnlyAfterTheBrokerConfirmedIt() {
        when(store.markPublished(message.id(), message.token(), NOW)).thenReturn(true);

        assertThat(relay.relayDue()).isEqualTo(1);

        var order = org.mockito.Mockito.inOrder(publisher, store);
        order.verify(publisher).publish(message);
        order.verify(store).markPublished(message.id(), message.token(), NOW);
        verify(store, never()).reschedule(any(), any(), any(), any());
    }

    @Test
    void aBrokerFailureNeverMarksPublishedAndSchedulesARetry() {
        doThrow(new PublishFailedException("broker down", null)).when(publisher).publish(message);

        relay.relayDue();

        verify(store, never()).markPublished(any(), any(), any());
        verify(store).reschedule(eq(message.id()), eq(message.token()), any(Instant.class), eq(NOW));
    }

    @Test
    void anUnexpectedErrorIsTreatedLikeABrokerFailure() {
        doThrow(new IllegalStateException("boom")).when(publisher).publish(message);
        relay.relayDue();
        verify(store, never()).markPublished(any(), any(), any());
        verify(store).reschedule(eq(message.id()), eq(message.token()), any(Instant.class), eq(NOW));
    }

    @Test
    void losingTheLeaseAfterPublishingIsNotAnError() {
        when(store.markPublished(any(), any(), any())).thenReturn(false);
        relay.relayDue(); // a duplicate is possible and allowed: consumers de-duplicate on eventId
    }

    @Test
    void doesNothingWhenNothingIsDue() {
        when(store.claimDue(10, NOW, Duration.ofSeconds(30))).thenReturn(List.of());
        assertThat(relay.relayDue()).isZero();
        verify(publisher, never()).publish(any());
    }
}
