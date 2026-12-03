package com.nextbank.notification.application;

import com.nextbank.notification.domain.Notification;
import com.nextbank.notification.domain.NotificationKind;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Builds the text of each notification. The address comes from the local projection of the customer events; a
 * customer whose profile this service has not (yet) heard of gets the SYNTHETIC fallback
 * {@code <customerId>@customers.nextbank.test}, which is never deliverable. That is a deliberate trade-off
 * (ADR-0012): failing the event instead would dead-letter every notice for accounts that never registered a
 * profile, and the sender would still have nowhere to deliver them.
 */
public final class NotificationFactory {

    private static final Map<String, String> REASONS = Map.of(
            "INSUFFICIENT_FUNDS", "the source account does not have enough available funds",
            "ACCOUNT_NOT_FOUND", "one of the accounts does not exist",
            "ACCOUNT_NOT_ACTIVE", "one of the accounts is frozen or closed",
            "REJECTED_BY_LEDGER", "the ledger rejected the request",
            "NOT_AUTHORIZED", "you are not allowed to transfer money out of that account",
            "RISK_REJECTED", "it was not approved by our security checks",
            "HOLD_EXPIRED", "it took too long to complete",
            "CUSTOMER_BLOCKED", "your profile is blocked, please contact support");

    private final Function<UUID, String> addresses;

    public NotificationFactory() {
        this(NotificationFactory::addressOf);
    }

    /** @param addresses resolves a customer to an address; called inside the event's transaction */
    public NotificationFactory(Function<UUID, String> addresses) {
        this.addresses = addresses;
    }

    /** The undeliverable fallback used when no real address is known. */
    public static String addressOf(UUID customerId) {
        return customerId + "@customers.nextbank.test";
    }

    public Notification sent(ReceivedEvent.TransferCompleted e, UUID payer) {
        return new Notification(UUID.randomUUID(), e.eventId(), payer, NotificationKind.TRANSFER_SENT, addresses.apply(payer),
                "You sent " + e.amount() + " " + e.currency(),
                "Your transfer " + e.transferId() + " of " + e.amount() + " " + e.currency() + " to account "
                        + e.toAccountId() + " was completed.");
    }

    public Notification received(ReceivedEvent.TransferCompleted e, UUID payee) {
        return new Notification(UUID.randomUUID(), e.eventId(), payee, NotificationKind.TRANSFER_RECEIVED,
                addresses.apply(payee), "You received " + e.amount() + " " + e.currency(),
                "Account " + e.toAccountId() + " received " + e.amount() + " " + e.currency() + " from account "
                        + e.fromAccountId() + " (transfer " + e.transferId() + ").");
    }

    public Notification failed(ReceivedEvent.TransferFailed e, UUID payer) {
        String reason = REASONS.getOrDefault(e.failureCode(), "it could not be completed");
        return new Notification(UUID.randomUUID(), e.eventId(), payer, NotificationKind.TRANSFER_FAILED,
                addresses.apply(payer), "Your transfer of " + e.amount() + " " + e.currency() + " failed",
                "Your transfer " + e.transferId() + " of " + e.amount() + " " + e.currency() + " to account "
                        + e.toAccountId() + " was not made: " + reason + ". No money was moved.");
    }
}
