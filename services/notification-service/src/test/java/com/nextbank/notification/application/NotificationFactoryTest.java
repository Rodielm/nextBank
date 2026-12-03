package com.nextbank.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.nextbank.notification.domain.NotificationKind;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NotificationFactoryTest {

    final NotificationFactory factory = new NotificationFactory();
    final UUID customer = UUID.randomUUID();
    final ReceivedEvent.TransferCompleted completed = new ReceivedEvent.TransferCompleted(UUID.randomUUID(),
            Instant.now(), UUID.randomUUID(), null, UUID.randomUUID(), UUID.randomUUID(), "30.00", "EUR");

    @Test
    void addressesAreSyntheticAndNeverARealDomain() {
        assertThat(NotificationFactory.addressOf(customer)).isEqualTo(customer + "@customers.nextbank.test");
    }

    @Test
    void sentAndReceivedMessagesAreDistinctAndAddressedToTheRightPerson() {
        var sent = factory.sent(completed, customer);
        var received = factory.received(completed, customer);
        assertThat(sent.kind()).isEqualTo(NotificationKind.TRANSFER_SENT);
        assertThat(sent.subject()).isEqualTo("You sent 30.00 EUR");
        assertThat(received.kind()).isEqualTo(NotificationKind.TRANSFER_RECEIVED);
        assertThat(received.subject()).isEqualTo("You received 30.00 EUR");
        assertThat(sent.toAddress()).isEqualTo(received.toAddress());
        assertThat(sent.eventId()).isEqualTo(completed.eventId());
    }

    @Test
    void failureReasonsAreHumanReadableAndUnknownOnesStillProduceAMessage() {
        var known = new ReceivedEvent.TransferFailed(UUID.randomUUID(), Instant.now(), UUID.randomUUID(), null,
                UUID.randomUUID(), UUID.randomUUID(), "5.00", "EUR", "ACCOUNT_NOT_ACTIVE");
        assertThat(factory.failed(known, customer).body()).contains("frozen or closed");
        var notOwner = new ReceivedEvent.TransferFailed(UUID.randomUUID(), Instant.now(), UUID.randomUUID(), null,
                UUID.randomUUID(), UUID.randomUUID(), "5.00", "EUR", "NOT_AUTHORIZED");
        assertThat(factory.failed(notOwner, customer).body()).contains("not allowed to transfer money out of that account");
        var future = new ReceivedEvent.TransferFailed(known.eventId(), Instant.now(), known.transferId(), null,
                known.fromAccountId(), known.toAccountId(), "5.00", "EUR", "SOMETHING_NEW");
        assertThat(factory.failed(future, customer).body()).contains("could not be completed");
        assertThat(factory.failed(failedWith("RISK_REJECTED"), customer).body()).contains("not approved by our security checks");
        assertThat(factory.failed(failedWith("HOLD_EXPIRED"), customer).body()).contains("took too long to complete");
        assertThat(factory.failed(failedWith("CUSTOMER_BLOCKED"), customer).body()).contains("profile is blocked");
    }

    private static ReceivedEvent.TransferFailed failedWith(String code) {
        return new ReceivedEvent.TransferFailed(UUID.randomUUID(), Instant.now(), UUID.randomUUID(), null,
                UUID.randomUUID(), UUID.randomUUID(), "5.00", "EUR", code);
    }
}
