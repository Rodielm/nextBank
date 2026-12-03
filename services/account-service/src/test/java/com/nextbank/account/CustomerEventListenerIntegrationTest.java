package com.nextbank.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nextbank.account.application.CustomerBlockService;
import com.nextbank.account.domain.CustomerId;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SNS (customer topic) -> SQS -> @SqsListener -> PostgreSQL, for real on the local emulator. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "nextbank.customer-events.listener.enabled=true")
class CustomerEventListenerIntegrationTest {

    static final String TOPIC_ARN;
    static final String QUEUE = "it-account-customer-events";

    static {
        var sns = Floci.sns();
        var sqs = Floci.sqs();
        TOPIC_ARN = sns.createTopic(b -> b.name("nextbank-customer-events")).topicArn();
        String url = sqs.createQueue(b -> b.queueName(QUEUE)).queueUrl();
        String arn = sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNamesWithStrings("QueueArn"))
                .attributesAsStrings().get("QueueArn");
        sns.subscribe(b -> b.topicArn(TOPIC_ARN).protocol("sqs").endpoint(arn)
                .attributes(Map.of("RawMessageDelivery", "true")));
    }

    @DynamicPropertySource
    static void aws(DynamicPropertyRegistry r) {
        r.add("spring.cloud.aws.endpoint", Floci::endpoint);
        r.add("spring.cloud.aws.credentials.access-key", () -> "test");
        r.add("spring.cloud.aws.credentials.secret-key", () -> "test");
        r.add("nextbank.customer-events.queue-name", () -> QUEUE);
    }

    @Autowired CustomerBlockService blocks;
    @Autowired JdbcTemplate jdbc;

    private static String event(String type, UUID customer, String occurredAt) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"source":"customer-service","occurredAt":"%s",
                 "data":{"customerId":"%s","someFutureField":"ignored"}}""".formatted(UUID.randomUUID(), type, occurredAt, customer);
    }

    private void publish(String body) {
        Floci.sns().publish(b -> b.topicArn(TOPIC_ARN).message(body));
    }

    private boolean blocked(UUID customer) {
        try {
            blocks.requireNotBlocked(new CustomerId(customer));
            return false;
        } catch (com.nextbank.account.application.CustomerBlockedException e) {
            return true;
        }
    }

    @Test
    void blockAndUnblockEventsReachTheLocalCopyAndOtherTypesAreIgnored() {
        UUID customer = UUID.randomUUID();
        publish(event("CustomerRegistered", customer, "2026-12-03T10:00:00Z")); // not ours: ignored, not blocking
        publish(event("CustomerBlocked", customer, "2026-12-03T10:00:01Z"));
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(blocked(customer)).isTrue());

        publish(event("CustomerBlocked", customer, "2026-12-03T10:00:01Z"));   // duplicate delivery
        publish(event("CustomerUnblocked", customer, "2026-12-03T10:00:02Z"));
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(blocked(customer)).isFalse());

        publish(event("CustomerBlocked", customer, "2026-12-03T10:00:00.500Z")); // late, older than the unblock
        publish(event("CustomerBlocked", UUID.randomUUID(), "2026-12-03T10:00:03Z")); // marker for "queue drained"
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("select count(*) from customer_block", Integer.class)).isGreaterThanOrEqualTo(2));
        assertThat(blocked(customer)).isFalse();
    }
}
