package com.nextbank.customer.adapter.out.messaging;

import com.nextbank.customer.application.outbox.MessagePublisher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.sns.SnsClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "nextbank.outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
class SnsPublisherConfig {

    @Bean
    MessagePublisher snsMessagePublisher(SnsClient sns,
            @Value("${nextbank.messaging.customer-events-topic-arn}") String topicArn) {
        return new SnsMessagePublisher(sns, topicArn);
    }
}
