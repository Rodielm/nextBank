package com.nextbank.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nextbank.notification.application.port.AccountOwnerRepository;
import com.nextbank.notification.application.port.ContactRepository;
import com.nextbank.notification.application.port.InboxRepository;
import com.nextbank.notification.application.port.NotificationRepository;
import com.nextbank.notification.application.port.TransactionRunner;
import com.nextbank.notification.domain.Notification;
import com.nextbank.notification.domain.NotificationKind;
import com.nextbank.notification.domain.RecipientUnknownException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class EventProcessorTest {

    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    InboxRepository inbox = mock(InboxRepository.class);
    AccountOwnerRepository owners = mock(AccountOwnerRepository.class);
    ContactRepository contacts = mock(ContactRepository.class);
    NotificationRepository notifications = mock(NotificationRepository.class);
    TransactionRunner inline = new TransactionRunner() {
        @Override
        public <T> T inTransaction(Supplier<T> work) {
            return work.get();
        }
    };
    EventProcessor processor = new EventProcessor(inbox, owners, contacts, notifications, inline, new NotificationFactory(),
            Clock.fixed(NOW, ZoneOffset.UTC));

    final UUID payerAccount = UUID.randomUUID(), payeeAccount = UUID.randomUUID();
    final UUID payer = UUID.randomUUID(), payee = UUID.randomUUID();

    private ReceivedEvent.TransferCompleted completed() {
        return new ReceivedEvent.TransferCompleted(UUID.randomUUID(), NOW, UUID.randomUUID(), null, payerAccount,
                payeeAccount, "30.00", "EUR");
    }

    @Test
    void anAccountOpenedEventTeachesUsWhoOwnsTheAccount() {
        var e = new ReceivedEvent.AccountOpened(UUID.randomUUID(), NOW, payerAccount, payer);
        when(inbox.recordIfNew(e.eventId(), NOW)).thenReturn(true);

        assertThat(processor.process(e)).isEqualTo(ProcessingResult.PROCESSED);

        verify(owners).upsert(payerAccount, payer, NOW);
    }

    @Test
    void aCustomerEventTeachesUsTheAddress() {
        UUID customer = UUID.randomUUID();
        var e = new ReceivedEvent.CustomerContactLearned(UUID.randomUUID(), NOW, customer, "alice@example.test");
        when(inbox.recordIfNew(e.eventId(), NOW)).thenReturn(true);

        assertThat(processor.process(e)).isEqualTo(ProcessingResult.PROCESSED);

        verify(contacts).upsertIfNewer(customer, "alice@example.test", NOW, NOW);
        verify(notifications, never()).insertIfAbsent(any(), any());
    }

    @Test
    void aDuplicateCustomerEventChangesNothing() {
        var e = new ReceivedEvent.CustomerContactLearned(UUID.randomUUID(), NOW, UUID.randomUUID(), "a@example.test");
        when(inbox.recordIfNew(e.eventId(), NOW)).thenReturn(false);

        assertThat(processor.process(e)).isEqualTo(ProcessingResult.DUPLICATE);

        verify(contacts, never()).upsertIfNewer(any(), any(), any(), any());
    }

    @Test
    void noticesGoToTheKnownAddressAndFallBackToTheSyntheticOneWhenUnknown() {
        EventProcessor withAddressBook = new EventProcessor(inbox, owners, contacts, notifications, inline,
                new NotificationFactory(id -> id.equals(payer) ? "payer@example.test" : NotificationFactory.addressOf(id)),
                Clock.fixed(NOW, ZoneOffset.UTC));
        var e = completed();
        when(inbox.recordIfNew(e.eventId(), NOW)).thenReturn(true);
        when(owners.findCustomer(payerAccount)).thenReturn(Optional.of(payer));
        when(owners.findCustomer(payeeAccount)).thenReturn(Optional.of(payee));

        withAddressBook.process(e);

        ArgumentCaptor<Notification> sent = ArgumentCaptor.forClass(Notification.class);
        verify(notifications, org.mockito.Mockito.times(2)).insertIfAbsent(sent.capture(), any());
        assertThat(sent.getAllValues()).filteredOn(n -> n.customerId().equals(payer))
                .extracting(Notification::toAddress).containsExactly("payer@example.test");
        assertThat(sent.getAllValues()).filteredOn(n -> n.customerId().equals(payee))
                .extracting(Notification::toAddress).containsExactly(NotificationFactory.addressOf(payee));
    }

    @Test
    void aCompletedTransferNotifiesBothThePayerAndThePayee() {
        var e = completed();
        when(inbox.recordIfNew(e.eventId(), NOW)).thenReturn(true);
        when(owners.findCustomer(payerAccount)).thenReturn(Optional.of(payer));
        when(owners.findCustomer(payeeAccount)).thenReturn(Optional.of(payee));

        processor.process(e);

        ArgumentCaptor<Notification> sent = ArgumentCaptor.forClass(Notification.class);
        verify(notifications, org.mockito.Mockito.times(2)).insertIfAbsent(sent.capture(), any());
        assertThat(sent.getAllValues()).extracting(Notification::kind)
                .containsExactlyInAnyOrder(NotificationKind.TRANSFER_SENT, NotificationKind.TRANSFER_RECEIVED);
        assertThat(sent.getAllValues()).extracting(Notification::customerId).containsExactlyInAnyOrder(payer, payee);
        assertThat(sent.getAllValues()).allSatisfy(n -> assertThat(n.eventId()).isEqualTo(e.eventId()));
    }

    @Test
    void aFailedTransferNotifiesOnlyThePayerWithTheReason() {
        var e = new ReceivedEvent.TransferFailed(UUID.randomUUID(), NOW, UUID.randomUUID(), null, payerAccount, payeeAccount,
                "500.00", "EUR", "INSUFFICIENT_FUNDS");
        when(inbox.recordIfNew(e.eventId(), NOW)).thenReturn(true);
        when(owners.findCustomer(payerAccount)).thenReturn(Optional.of(payer));

        processor.process(e);

        ArgumentCaptor<Notification> n = ArgumentCaptor.forClass(Notification.class);
        verify(notifications).insertIfAbsent(n.capture(), any());
        assertThat(n.getValue().kind()).isEqualTo(NotificationKind.TRANSFER_FAILED);
        assertThat(n.getValue().customerId()).isEqualTo(payer);
        assertThat(n.getValue().body()).contains("not have enough available funds").contains("No money was moved");
    }

    @Test
    void aFailureIsToldToWhoeverTriedItNotToTheOwnerOfTheSourceAccount() {
        UUID intruder = UUID.randomUUID();
        var e = new ReceivedEvent.TransferFailed(UUID.randomUUID(), NOW, UUID.randomUUID(), intruder, payerAccount,
                payeeAccount, "10.00", "EUR", "NOT_AUTHORIZED");
        when(inbox.recordIfNew(e.eventId(), NOW)).thenReturn(true);
        when(owners.findCustomer(payerAccount)).thenReturn(Optional.of(payer)); // the real owner, who must NOT be told

        processor.process(e);

        ArgumentCaptor<Notification> n = ArgumentCaptor.forClass(Notification.class);
        verify(notifications).insertIfAbsent(n.capture(), any());
        assertThat(n.getValue().customerId()).isEqualTo(intruder);
        assertThat(n.getValue().body()).contains("not allowed to transfer money out of that account");
        verify(owners, never()).findCustomer(payerAccount); // not even looked up: no dependency on the projection
    }

    @Test
    void aCompletedTransferUsesTheInitiatorAsPayerWhenKnown() {
        UUID initiator = UUID.randomUUID();
        var e = new ReceivedEvent.TransferCompleted(UUID.randomUUID(), NOW, UUID.randomUUID(), initiator, payerAccount,
                payeeAccount, "5.00", "EUR");
        when(inbox.recordIfNew(e.eventId(), NOW)).thenReturn(true);
        when(owners.findCustomer(payeeAccount)).thenReturn(Optional.of(payee));

        processor.process(e);

        ArgumentCaptor<Notification> n = ArgumentCaptor.forClass(Notification.class);
        verify(notifications, org.mockito.Mockito.times(2)).insertIfAbsent(n.capture(), any());
        assertThat(n.getAllValues()).extracting(Notification::customerId).containsExactlyInAnyOrder(initiator, payee);
        verify(owners, never()).findCustomer(payerAccount);
    }

    @Test
    void aDuplicateDoesNothingAtAll() {
        var e = completed();
        when(inbox.recordIfNew(e.eventId(), NOW)).thenReturn(false);

        assertThat(processor.process(e)).isEqualTo(ProcessingResult.DUPLICATE);

        verify(owners, never()).findCustomer(any());
        verify(notifications, never()).insertIfAbsent(any(), any());
    }

    @Test
    void anUnknownOwnerAbortsSoTheMessageCanBeRetriedLater() {
        var e = completed();
        when(inbox.recordIfNew(e.eventId(), NOW)).thenReturn(true);
        when(owners.findCustomer(payerAccount)).thenReturn(Optional.empty());

        // the exception makes the surrounding transaction roll back, inbox row included
        assertThatThrownBy(() -> processor.process(e)).isInstanceOf(RecipientUnknownException.class);

        verify(notifications, never()).insertIfAbsent(any(), any());
    }

    @Test
    void anIgnoredEventTouchesNothing() {
        assertThat(processor.process(new ReceivedEvent.Ignored(UUID.randomUUID(), "LoyaltyPointsAwarded")))
                .isEqualTo(ProcessingResult.IGNORED);
        verify(inbox, never()).recordIfNew(any(), any());
    }
}
