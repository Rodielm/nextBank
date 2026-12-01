package com.nextbank.notification.adapter.in.scheduling;

import com.nextbank.notification.application.NotificationDispatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "nextbank.notification.dispatcher.enabled", havingValue = "true", matchIfMissing = true)
class NotificationDispatcherScheduler {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcherScheduler.class);

    private final NotificationDispatcher dispatcher;

    NotificationDispatcherScheduler(NotificationDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${nextbank.notification.dispatcher.poll-interval:250ms}")
    void poll() {
        try {
            dispatcher.dispatchDue();
        } catch (RuntimeException e) {
            log.error("Notification dispatch round failed", e);
        }
    }
}
