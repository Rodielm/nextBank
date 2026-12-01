package com.nextbank.customer.config;

import com.nextbank.customer.application.outbox.MessagePublisher;
import com.nextbank.customer.application.outbox.OutboxRelay;
import com.nextbank.customer.application.outbox.OutboxStore;
import com.nextbank.customer.application.outbox.RetryPolicy;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** The relay beans exist only when enabled, so a missing topic ARN fails fast exactly where it matters. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "nextbank.outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
class MessagingConfig {

    @Bean
    OutboxRelay outboxRelay(OutboxStore store, MessagePublisher publisher, Clock clock,
            @Value("${nextbank.outbox.relay.batch-size:50}") int batchSize,
            @Value("${nextbank.outbox.relay.lease:30s}") Duration lease,
            @Value("${nextbank.outbox.relay.retry.base:500ms}") Duration retryBase,
            @Value("${nextbank.outbox.relay.retry.cap:1m}") Duration retryCap) {
        return new OutboxRelay(store, publisher, new RetryPolicy(retryBase, retryCap, ThreadLocalRandom.current()),
                clock, batchSize, lease);
    }
}
