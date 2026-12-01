package com.nextbank.notification.application;

import com.nextbank.notification.domain.Notification;
import com.nextbank.notification.domain.NotificationKind;
import java.util.Map;
import java.util.UUID;

/**
 * Builds the text of each notification. Addresses are SYNTHETIC: there is no Customer context yet, so the
 * recipient is {@code <customerId>@customers.nextbank.test}. When a Customer Service exists the address will
 * come from a projection of its CustomerRegistered events, and only {@link #addressOf} changes.
 */
public final class NotificationFactory {

    private static final Map<String, String> REASONS = Map.of(
            "INSUFFICIENT_FUNDS", "the source account does not have enough available funds",
            "ACCOUNT_NOT_FOUND", "one of the accounts does not exist",
            "ACCOUNT_NOT_ACTIVE", "one of the accounts is frozen or closed",
            "REJECTED_BY_LEDGER", "the ledger rejected the request",
            "NOT_AUTHORIZED", "you are not allowed to transfer money out of that account");

    public static String addressOf(UUID customerId) {
        return customerId + "@customers.nextbank.test";
    }

    public Notification sent(ReceivedEvent.TransferCompleted e, UUID payer) {
        return new Notification(UUID.randomUUID(), e.eventId(), payer, NotificationKind.TRANSFER_SENT, addressOf(payer),
                "You sent " + e.amount() + " " + e.currency(),
                "Your transfer " + e.transferId() + " of " + e.amount() + " " + e.currency() + " to account "
                        + e.toAccountId() + " was completed.");
    }

    public Notification received(ReceivedEvent.TransferCompleted e, UUID payee) {
        return new Notification(UUID.randomUUID(), e.eventId(), payee, NotificationKind.TRANSFER_RECEIVED,
                addressOf(payee), "You received " + e.amount() + " " + e.currency(),
                "Account " + e.toAccountId() + " received " + e.amount() + " " + e.currency() + " from account "
                        + e.fromAccountId() + " (transfer " + e.transferId() + ").");
    }

    public Notification failed(ReceivedEvent.TransferFailed e, UUID payer) {
        String reason = REASONS.getOrDefault(e.failureCode(), "it could not be completed");
        return new Notification(UUID.randomUUID(), e.eventId(), payer, NotificationKind.TRANSFER_FAILED,
                addressOf(payer), "Your transfer of " + e.amount() + " " + e.currency() + " failed",
                "Your transfer " + e.transferId() + " of " + e.amount() + " " + e.currency() + " to account "
                        + e.toAccountId() + " was not made: " + reason + ". No money was moved.");
    }
}
