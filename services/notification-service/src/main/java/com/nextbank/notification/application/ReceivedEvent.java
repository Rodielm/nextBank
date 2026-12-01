package com.nextbank.notification.application;

import java.time.Instant;
import java.util.UUID;

/** The events this service understands, already parsed and validated by the inbound adapter. */
public sealed interface ReceivedEvent {

    UUID eventId();

    record AccountOpened(UUID eventId, Instant occurredAt, UUID accountId, UUID customerId) implements ReceivedEvent {}

    /** {@code initiatedBy} is null for events published before the field existed. */
    record TransferCompleted(UUID eventId, Instant occurredAt, UUID transferId, UUID initiatedBy, UUID fromAccountId,
            UUID toAccountId, String amount, String currency) implements ReceivedEvent {}

    record TransferFailed(UUID eventId, Instant occurredAt, UUID transferId, UUID initiatedBy, UUID fromAccountId,
            UUID toAccountId, String amount, String currency, String failureCode) implements ReceivedEvent {}

    /** CustomerRegistered and CustomerEmailChanged both carry the full current address, so one shape serves both. */
    record CustomerContactLearned(UUID eventId, Instant occurredAt, UUID customerId, String email)
            implements ReceivedEvent {}

    /** A well-formed event of a type this service does not care about: acknowledged and dropped. */
    record Ignored(UUID eventId, String eventType) implements ReceivedEvent {}
}
