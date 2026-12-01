package com.nextbank.notification.application;

import com.nextbank.notification.application.port.EmailSender;
import com.nextbank.notification.application.port.NotificationRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends PENDING notifications and tracks the result. At-least-once: the notification is marked SENT only after
 * the mail server accepted it, so a crash in between can send the same email twice (it carries a stable
 * Message-ID so that is detectable). After {@code maxAttempts} failed deliveries it is marked FAILED, which is
 * acceptable here because an email, unlike a money movement, can be lost without harming financial integrity.
 */
public class NotificationDispatcher {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

    private final NotificationRepository notifications;
    private final EmailSender sender;
    private final RetryPolicy retryPolicy;
    private final Clock clock;
    private final int batchSize;
    private final Duration lease;
    private final int maxAttempts;

    public NotificationDispatcher(NotificationRepository notifications, EmailSender sender, RetryPolicy retryPolicy,
            Clock clock, int batchSize, Duration lease, int maxAttempts) {
        this.notifications = notifications;
        this.sender = sender;
        this.retryPolicy = retryPolicy;
        this.clock = clock;
        this.batchSize = batchSize;
        this.lease = lease;
        this.maxAttempts = maxAttempts;
    }

    /** @return how many notifications were claimed in this round */
    public int dispatchDue() {
        List<ClaimedNotification> claimed = notifications.claimDue(batchSize, clock.instant(), lease);
        for (ClaimedNotification claim : claimed) {
            try {
                dispatch(claim);
            } catch (RuntimeException e) {
                log.error("Could not finish notification {}; it will be retried after its lease expires",
                        claim.notification().id(), e);
            }
        }
        return claimed.size();
    }

    private void dispatch(ClaimedNotification claim) {
        var n = claim.notification();
        try {
            sender.send(n);
        } catch (EmailSender.EmailDeliveryException | RuntimeException e) {
            Instant now = clock.instant();
            String error = abbreviate(e.getMessage());
            if (claim.attempts() >= maxAttempts) {
                notifications.markFailed(n.id(), claim.token(), error, now);
                log.error("Giving up on notification {} after {} attempts: {}", n.id(), claim.attempts(), error);
            } else {
                Duration delay = retryPolicy.delayAfter(claim.attempts());
                notifications.reschedule(n.id(), claim.token(), now.plus(delay), error, now);
                log.warn("Email for notification {} not sent (attempt {}): {}. Retrying in {} ms", n.id(),
                        claim.attempts(), error, delay.toMillis());
            }
            return;
        }
        if (notifications.markSent(n.id(), claim.token(), clock.instant())) {
            log.info("Notification {} sent to {}", n.id(), n.toAddress());
        } else {
            log.warn("Lease lost for notification {} after sending; another dispatcher may send it again", n.id());
        }
    }

    private static String abbreviate(String message) {
        String m = message == null ? "unknown error" : message;
        return m.length() <= 500 ? m : m.substring(0, 500);
    }
}
