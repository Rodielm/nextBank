package com.nextbank.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nextbank.transfer.adapter.out.messaging.JsonShapeAccess;
import com.nextbank.transfer.application.TransferCommand;
import com.nextbank.transfer.application.TransferInitiationService;
import com.nextbank.transfer.application.TransferProcessor;
import com.nextbank.transfer.domain.Money;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import tools.jackson.databind.json.JsonMapper;

/** Producer side end to end: transfer outcome -> outbox -> relay -> SNS -> SQS (Floci), contract checked on the wire. */
@Import({TestcontainersConfiguration.class, TestSecurity.class})
@SpringBootTest(properties = {
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=",
        "nextbank.transfer.processor.enabled=false",
        "nextbank.outbox.relay.enabled=true",
        "nextbank.outbox.relay.poll-interval=100ms",
        "nextbank.ledger.circuit-breaker.window-size=1000",
        "nextbank.ledger.circuit-breaker.minimum-calls=1000"})
class TransferOutboxRelayIntegrationTest {

    static final String TOPIC_ARN;
    static final String QUEUE_URL;

    static {
        var sns = Floci.sns();
        var sqs = Floci.sqs();
        TOPIC_ARN = sns.createTopic(b -> b.name("nextbank-transfer-events")).topicArn();
        QUEUE_URL = sqs.createQueue(b -> b.queueName("it-transfer-events")).queueUrl();
        String queueArn = sqs.getQueueAttributes(b -> b.queueUrl(QUEUE_URL).attributeNamesWithStrings("QueueArn"))
                .attributesAsStrings().get("QueueArn");
        sns.subscribe(b -> b.topicArn(TOPIC_ARN).protocol("sqs").endpoint(queueArn)
                .attributes(Map.of("RawMessageDelivery", "true")));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.cloud.aws.endpoint", Floci::endpoint);
        r.add("spring.cloud.aws.credentials.access-key", () -> "test");
        r.add("spring.cloud.aws.credentials.secret-key", () -> "test");
        r.add("nextbank.messaging.transfer-events-topic-arn", () -> TOPIC_ARN);
        r.add("nextbank.ledger.base-url", LedgerStub.SERVER::baseUrl);
        TestJwt.register(r);
    }

    @Autowired TransferInitiationService initiation;
    @Autowired TransferProcessor processor;
    @Autowired JdbcTemplate jdbc;
    final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void clean() {
        jdbc.execute("truncate table transfer");
        jdbc.execute("truncate table outbox_event");
        LedgerStub.reset();
        var sqs = Floci.sqs();
        sqs.purgeQueue(b -> b.queueUrl(QUEUE_URL));
    }

    private void transfer(String correlationId) {
        initiation.initiate(Callers.anyCustomer(), UUID.randomUUID(), new TransferCommand(UUID.randomUUID(), UUID.randomUUID(),
                Money.eur("30.00"), correlationId));
    }

    private List<Message> receive(int expected) {
        var sqs = Floci.sqs();
        List<Message> all = new ArrayList<>();
        await().atMost(Duration.ofSeconds(20)).until(() -> {
            all.addAll(sqs.receiveMessage(b -> b.queueUrl(QUEUE_URL).maxNumberOfMessages(10).waitTimeSeconds(1)
                    .messageAttributeNames("All")).messages());
            return all.size() >= expected;
        });
        return all;
    }

    private void assertMatchesContract(Message message, String golden) throws Exception {
        var actual = json.readTree(message.body());
        var expected = json.readTree(Files.readString(Path.of("../../contracts/events/v1/" + golden + ".example.json")));
        assertThat(JsonShapeAccess.of(actual)).isEqualTo(JsonShapeAccess.of(expected));
    }

    @Test
    void aCompletedTransferIsAnnouncedOnTheBrokerAndMatchesTheContract() throws Exception {
        transfer("wire-trace");
        LedgerStub.executes(UUID.randomUUID());
        processor.processDue();

        Message m = receive(1).getFirst();

        assertThat(m.messageAttributes().get("eventType").stringValue()).isEqualTo("TransferCompleted");
        assertMatchesContract(m, "TransferCompleted");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "select count(*) from outbox_event where published_at is null", Integer.class)).isZero());
    }

    @Test
    void aRefusedTransferIsAnnouncedAsFailedAndMatchesTheContract() throws Exception {
        transfer("wire-trace");
        LedgerStub.refuses(422, "insufficient-funds");
        processor.processDue();

        Message m = receive(1).getFirst();

        assertThat(m.messageAttributes().get("eventType").stringValue()).isEqualTo("TransferFailed");
        assertMatchesContract(m, "TransferFailed");
        assertThat(json.readTree(m.body()).path("data").path("failureCode").asString()).isEqualTo("INSUFFICIENT_FUNDS");
    }
}
