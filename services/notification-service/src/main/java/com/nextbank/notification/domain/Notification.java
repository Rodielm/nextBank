package com.nextbank.notification.domain;

import java.util.Objects;
import java.util.UUID;

/** A message to one customer, caused by one event. {@code (eventId, customerId, kind)} is unique. */
public record Notification(UUID id, UUID eventId, UUID customerId, NotificationKind kind, String toAddress,
        String subject, String body) {

    public Notification {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(toAddress, "toAddress");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(body, "body");
    }
}
