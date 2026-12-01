package com.nextbank.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nextbank.account.application.AccountLifecycleService;
import com.nextbank.account.domain.CustomerId;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import tools.jackson.databind.json.JsonMapper;

/** The real thing end to end on the producer side: Postgres outbox -> relay -> SNS -> SQS (Floci). */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "nextbank.outbox.relay.enabled=true",
        "nextbank.outbox.relay.poll-interval=100ms"})
class OutboxRelayIntegrationTest {

    static final String TOPIC_ARN;
    static final String QUEUE_URL;

    static {
        var sns = Floci.sns();
        var sqs = Floci.sqs();
        TOPIC_ARN = sns.createTopic(b -> b.name("nextbank-account-events")).topicArn();
        QUEUE_URL = sqs.createQueue(b -> b.queueName("it-account-events")).queueUrl();
        String queueArn = sqs.getQueueAttributes(b -> b.queueUrl(QUEUE_URL).attributeNamesWithStrings("QueueArn"))
                .attributesAsStrings().get("QueueArn");
        sns.subscribe(b -> b.topicArn(TOPIC_ARN).protocol("sqs").endpoint(queueArn)
                .attributes(Map.of("RawMessageDelivery", "true")));
    }

    @DynamicPropertySource
    static void aws(DynamicPropertyRegistry r) {
        r.add("spring.cloud.aws.endpoint", Floci::endpoint);
        r.add("spring.cloud.aws.credentials.access-key", () -> "test");
        r.add("spring.cloud.aws.credentials.secret-key", () -> "test");
        r.add("nextbank.messaging.account-events-topic-arn", () -> TOPIC_ARN);
    }

    @Autowired AccountLifecycleService lifecycle;
    @Autowired JdbcTemplate jdbc;
    final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void drain() {
        var sqs = Floci.sqs();
        while (!sqs.receiveMessage(b -> b.queueUrl(QUEUE_URL).waitTimeSeconds(0).maxNumberOfMessages(10)).messages().isEmpty()) {
            sqs.purgeQueue(b -> b.queueUrl(QUEUE_URL));
        }
    }

    private List<Message> receive(int expected) {
        var sqs = Floci.sqs();
        List<Message> all = new ArrayList<>();
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            var batch = sqs.receiveMessage(b -> b.queueUrl(QUEUE_URL).maxNumberOfMessages(10).waitTimeSeconds(1)
                    .messageAttributeNames("All").messageSystemAttributeNames(MessageSystemAttributeName.ALL)).messages();
            all.addAll(batch);
            return all.size() >= expected;
        });
        return all;
    }

    @Test
    void aCommittedAccountReachesTheQueueAndIsMarkedPublished() {
        UUID customer = UUID.randomUUID();
        UUID accountId = lifecycle.open(Callers.ADMIN, new CustomerId(customer), Currency.getInstance("EUR")).id().value();

        List<Message> messages = receive(1);

        var body = json.readTree(messages.getFirst().body());
        assertThat(body.path("eventType").asString()).isEqualTo("AccountOpened");
        assertThat(body.path("data").path("accountId").asString()).isEqualTo(accountId.toString());
        assertThat(body.path("data").path("customerId").asString()).isEqualTo(customer.toString());
        // the SNS message attributes survive raw delivery, so consumers can filter without parsing the body
        assertThat(messages.getFirst().messageAttributes().get("eventType").stringValue()).isEqualTo("AccountOpened");

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "select published_at is not null from outbox_event where aggregate_id = ?", Boolean.class, accountId)).isTrue());
    }

    @Test
    void theEventOnTheWireMatchesTheDocumentedContract() throws Exception {
        org.slf4j.MDC.put("correlationId", "wire-trace"); // as the web filter does for a real request
        try {
            lifecycle.open(Callers.ADMIN, new CustomerId(UUID.randomUUID()), Currency.getInstance("EUR"));
        } finally {
            org.slf4j.MDC.remove("correlationId");
        }
        var actual = json.readTree(receive(1).getFirst().body());
        var golden = json.readTree(Files.readString(Path.of("../../contracts/events/v1/AccountOpened.example.json")));

        assertThat(com.nextbank.account.adapter.out.messaging.JsonShapeAccess.of(actual))
                .isEqualTo(com.nextbank.account.adapter.out.messaging.JsonShapeAccess.of(golden));
    }

    @Test
    void everyCommittedAccountProducesExactlyOneDistinctEvent() {
        int n = 25;
        Set<UUID> expected = new HashSet<>();
        for (int i = 0; i < n; i++) {
            expected.add(lifecycle.open(Callers.ADMIN, new CustomerId(UUID.randomUUID()), Currency.getInstance("EUR")).id().value());
        }

        Set<UUID> delivered = new HashSet<>();
        for (Message m : receive(n)) {
            delivered.add(UUID.fromString(json.readTree(m.body()).path("data").path("accountId").asString()));
        }
        assertThat(delivered).containsAll(expected);
    }
}
