package com.nextbank.notification.application.port;

import com.nextbank.notification.application.ClaimedNotification;
import com.nextbank.notification.domain.Notification;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface NotificationRepository {

    /** @return false when an identical (event, customer, kind) notification already exists */
    boolean insertIfAbsent(Notification notification, Instant now);

    List<ClaimedNotification> claimDue(int max, Instant now, Duration lease);

    boolean markSent(UUID id, UUID token, Instant now);

    boolean markFailed(UUID id, UUID token, String error, Instant now);

    boolean reschedule(UUID id, UUID token, Instant nextAttemptAt, String error, Instant now);
}
