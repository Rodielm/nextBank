package com.nextbank.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nextbank.notification.application.port.EmailSender;
import com.nextbank.notification.application.port.NotificationRepository;
import com.nextbank.notification.domain.Notification;
import com.nextbank.notification.domain.NotificationKind;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NotificationDispatcherTest {

    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    NotificationRepository repository = mock(NotificationRepository.class);
    EmailSender sender = mock(EmailSender.class);
    NotificationDispatcher dispatcher;

    private ClaimedNotification claim(int attempts) {
        var n = new Notification(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), NotificationKind.TRANSFER_SENT,
                "c@x.test", "subject", "body");
        return new ClaimedNotification(n, UUID.randomUUID(), attempts);
    }

    @BeforeEach
    void setUp() {
        dispatcher = new NotificationDispatcher(repository, sender,
                new RetryPolicy(Duration.ofSeconds(1), Duration.ofSeconds(30), new Random(2)),
                Clock.fixed(NOW, ZoneOffset.UTC), 10, Duration.ofSeconds(30), 3);
    }

    @Test
    void marksSentOnlyAfterTheMailServerAcceptedTheMessage() throws Exception {
        var c = claim(1);
        when(repository.claimDue(10, NOW, Duration.ofSeconds(30))).thenReturn(List.of(c));
        when(repository.markSent(c.notification().id(), c.token(), NOW)).thenReturn(true);

        assertThat(dispatcher.dispatchDue()).isEqualTo(1);

        var order = org.mockito.Mockito.inOrder(sender, repository);
        order.verify(sender).send(c.notification());
        order.verify(repository).markSent(c.notification().id(), c.token(), NOW);
    }

    @Test
    void aDeliveryFailureIsRescheduledWithTheErrorRecorded() throws Exception {
        var c = claim(2);
        when(repository.claimDue(10, NOW, Duration.ofSeconds(30))).thenReturn(List.of(c));
        doThrow(new EmailSender.EmailDeliveryException("smtp down", null)).when(sender).send(c.notification());

        dispatcher.dispatchDue();

        verify(repository).reschedule(eq(c.notification().id()), eq(c.token()), any(Instant.class),
                eq("smtp down"), eq(NOW));
        verify(repository, never()).markSent(any(), any(), any());
        verify(repository, never()).markFailed(any(), any(), anyString(), any());
    }

    @Test
    void givesUpAfterTheMaximumNumberOfAttempts() throws Exception {
        var c = claim(3); // maxAttempts = 3
        when(repository.claimDue(10, NOW, Duration.ofSeconds(30))).thenReturn(List.of(c));
        doThrow(new EmailSender.EmailDeliveryException("mailbox unavailable", null)).when(sender).send(c.notification());

        dispatcher.dispatchDue();

        verify(repository).markFailed(c.notification().id(), c.token(), "mailbox unavailable", NOW);
        verify(repository, never()).reschedule(any(), any(), any(), anyString(), any());
    }

    @Test
    void oneBrokenNotificationDoesNotStarveTheRestOfTheBatch() throws Exception {
        var first = claim(1);
        var second = claim(1);
        when(repository.claimDue(10, NOW, Duration.ofSeconds(30))).thenReturn(List.of(first, second));
        when(repository.markSent(first.notification().id(), first.token(), NOW)).thenThrow(new IllegalStateException("db down"));
        when(repository.markSent(second.notification().id(), second.token(), NOW)).thenReturn(true);

        assertThat(dispatcher.dispatchDue()).isEqualTo(2);

        verify(sender).send(second.notification());
        verify(repository).markSent(second.notification().id(), second.token(), NOW);
    }

    @Test
    void losingTheLeaseAfterSendingIsNotAnError() throws Exception {
        var c = claim(1);
        when(repository.claimDue(10, NOW, Duration.ofSeconds(30))).thenReturn(List.of(c));
        when(repository.markSent(any(), any(), any())).thenReturn(false);
        dispatcher.dispatchDue();
    }
}
