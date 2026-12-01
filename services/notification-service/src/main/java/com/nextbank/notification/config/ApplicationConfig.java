package com.nextbank.notification.config;

import com.nextbank.notification.adapter.out.mail.MailConfig;
import com.nextbank.notification.application.EventProcessor;
import com.nextbank.notification.application.NotificationDispatcher;
import com.nextbank.notification.application.NotificationFactory;
import com.nextbank.notification.application.RetryPolicy;
import com.nextbank.notification.application.port.AccountOwnerRepository;
import com.nextbank.notification.application.port.ContactRepository;
import com.nextbank.notification.application.port.EmailSender;
import com.nextbank.notification.application.port.InboxRepository;
import com.nextbank.notification.application.port.NotificationRepository;
import com.nextbank.notification.application.port.TransactionRunner;
import io.awspring.cloud.sqs.listener.errorhandler.AsyncErrorHandler;
import io.awspring.cloud.sqs.listener.errorhandler.ExponentialBackoffErrorHandler;
import io.awspring.cloud.sqs.listener.errorhandler.Jitter;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Wires the framework-free application layer. Every tunable is an explicit property. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Import(MailConfig.class)
class ApplicationConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    EventProcessor eventProcessor(InboxRepository inbox, AccountOwnerRepository owners, ContactRepository contacts,
            NotificationRepository notifications, TransactionRunner transactions, Clock clock) {
        NotificationFactory factory = new NotificationFactory(
                id -> contacts.findEmail(id).orElseGet(() -> NotificationFactory.addressOf(id)));
        return new EventProcessor(inbox, owners, contacts, notifications, transactions, factory, clock);
    }

    @Bean
    NotificationDispatcher notificationDispatcher(NotificationRepository notifications, EmailSender sender, Clock clock,
            @Value("${nextbank.notification.dispatcher.batch-size:20}") int batchSize,
            @Value("${nextbank.notification.dispatcher.lease:30s}") Duration lease,
            @Value("${nextbank.notification.dispatcher.max-attempts:8}") int maxAttempts,
            @Value("${nextbank.notification.dispatcher.retry.base:1s}") Duration retryBase,
            @Value("${nextbank.notification.dispatcher.retry.cap:2m}") Duration retryCap) {
        return new NotificationDispatcher(notifications, sender,
                new RetryPolicy(retryBase, retryCap, ThreadLocalRandom.current()), clock, batchSize, lease, maxAttempts);
    }

    /**
     * Redelivery backoff for messages whose processing failed: the visibility timeout grows with the receive
     * count (initial * multiplier^(n-1), capped) with full jitter, so a failing message is neither retried in a
     * hot loop nor in lock-step with others. After maxReceiveCount the queue's redrive policy sends it to the DLQ.
     */
    @Bean
    AsyncErrorHandler<Object> sqsBackoffErrorHandler(
            @Value("${nextbank.notification.redelivery.initial-seconds:2}") int initialSeconds,
            @Value("${nextbank.notification.redelivery.max-seconds:60}") int maxSeconds) {
        return ExponentialBackoffErrorHandler.<Object>builder().initialVisibilityTimeoutSeconds(initialSeconds)
                .multiplier(2.0).maxVisibilityTimeoutSeconds(maxSeconds).jitter(Jitter.FULL).build();
    }
}
