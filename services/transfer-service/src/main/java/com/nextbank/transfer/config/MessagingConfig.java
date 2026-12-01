package com.nextbank.transfer.config;

import com.nextbank.transfer.application.RetryPolicy;
import com.nextbank.transfer.application.outbox.MessagePublisher;
import com.nextbank.transfer.application.outbox.OutboxRelay;
import com.nextbank.transfer.application.outbox.OutboxStore;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The relay beans exist only when enabled, so a missing topic ARN fails fast exactly where it matters. */
@Configuration(proxyBeanMethods = false)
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
