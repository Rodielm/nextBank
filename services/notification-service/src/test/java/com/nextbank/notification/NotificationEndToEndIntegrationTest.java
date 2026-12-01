package com.nextbank.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nextbank.notification.application.NotificationFactory;
import java.time.Duration;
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

/**
 * The consumer, for real: SQS (Floci) -> @SqsListener -> inbox/projection/notification (PostgreSQL) -> dispatcher
 * -> SMTP (Mailpit). Failure scenarios of the brief: duplicates, out-of-order, poison messages, DLQ.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "nextbank.notification.listener.enabled=true",
        "nextbank.notification.dispatcher.enabled=true",
        "nextbank.notification.dispatcher.poll-interval=100ms",
        "nextbank.notification.dispatcher.retry.base=50ms",
        "nextbank.notification.dispatcher.retry.cap=200ms",
        "nextbank.notification.redelivery.initial-seconds=1",
        "nextbank.notification.redelivery.max-seconds=3",
        "spring.cloud.aws.sqs.listener.poll-timeout=1s"})
class NotificationEndToEndIntegrationTest {

    static final int MAX_RECEIVES = 3;
    static final String QUEUE_NAME = "it-notification-events";
    static final String QUEUE_URL;
    static final String DLQ_URL;
    static final String TOPIC_ARN;

    static {
        var sqs = Floci.sqs();
        var sns = Floci.sns();
        DLQ_URL = sqs.createQueue(b -> b.queueName(QUEUE_NAME + "-dlq")).queueUrl();
        String dlqArn = sqs.getQueueAttributes(b -> b.queueUrl(DLQ_URL).attributeNamesWithStrings("QueueArn"))
                .attributesAsStrings().get("QueueArn");
        String redrive = "{\"deadLetterTargetArn\":\"" + dlqArn + "\",\"maxReceiveCount\":\"" + MAX_RECEIVES + "\"}";
        QUEUE_URL = sqs.createQueue(b -> b.queueName(QUEUE_NAME)
                .attributesWithStrings(Map.of("VisibilityTimeout", "10", "RedrivePolicy", redrive))).queueUrl();
        String queueArn = sqs.getQueueAttributes(b -> b.queueUrl(QUEUE_URL).attributeNamesWithStrings("QueueArn"))
                .attributesAsStrings().get("QueueArn");
        TOPIC_ARN = sns.createTopic(b -> b.name("it-account-events")).topicArn();
        sns.subscribe(b -> b.topicArn(TOPIC_ARN).protocol("sqs").endpoint(queueArn)
                .attributes(Map.of("RawMessageDelivery", "true")));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.cloud.aws.endpoint", Floci::endpoint);
        r.add("spring.cloud.aws.credentials.access-key", () -> "test");
        r.add("spring.cloud.aws.credentials.secret-key", () -> "test");
        r.add("nextbank.notification.queue-name", () -> QUEUE_NAME);
        r.add("spring.mail.host", Mailpit::smtpHost);
        r.add("spring.mail.port", () -> String.valueOf(Mailpit.smtpPort()));
    }

    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void drain() {
        var sqs = Floci.sqs();
        sqs.purgeQueue(b -> b.queueUrl(DLQ_URL));
    }

    // ---- helpers to speak the wire contract ------------------------------------------------------

    private static String envelope(UUID eventId, String type, String data) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"source":"it","occurredAt":"2026-11-30T12:00:00Z",
                 "correlationId":"it-trace","data":%s}""".formatted(eventId, type, data);
    }

    private static String accountOpened(UUID eventId, UUID account, UUID customer) {
        return envelope(eventId, "AccountOpened", "{\"accountId\":\"%s\",\"customerId\":\"%s\",\"currency\":\"EUR\"}"
                .formatted(account, customer));
    }

    private static String transferCompleted(UUID eventId, UUID from, UUID to) {
        return envelope(eventId, "TransferCompleted", ("{\"transferId\":\"%s\",\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\","
                + "\"amount\":{\"amount\":\"30.00\",\"currency\":\"EUR\"},\"ledgerTransactionId\":\"%s\"}")
                .formatted(UUID.randomUUID(), from, to, UUID.randomUUID()));
    }

    private static String transferFailed(UUID eventId, UUID from, UUID to) {
        return envelope(eventId, "TransferFailed", ("{\"transferId\":\"%s\",\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\","
                + "\"amount\":{\"amount\":\"500.00\",\"currency\":\"EUR\"},\"failureCode\":\"INSUFFICIENT_FUNDS\"}")
                .formatted(UUID.randomUUID(), from, to));
    }

    private static void send(String body) {
        Floci.sqs().sendMessage(b -> b.queueUrl(QUEUE_URL).messageBody(body));
    }

    private static List<Mailpit.Mail> mailTo(UUID customer) {
        return Mailpit.sentTo(NotificationFactory.addressOf(customer));
    }

    private void awaitMails(UUID customer, int expected) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(mailTo(customer)).hasSize(expected));
    }

    /** Two customers with one account each, known to the service through real AccountOpened events. */
    private record Pair(UUID payerAcc, UUID payer, UUID payeeAcc, UUID payee) {}

    private Pair knownPair() {
        Pair p = new Pair(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        send(accountOpened(UUID.randomUUID(), p.payerAcc(), p.payer()));
        send(accountOpened(UUID.randomUUID(), p.payeeAcc(), p.payee()));
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.queryForObject(
                "select count(*) from account_owner where account_id in (?, ?)", Integer.class, p.payerAcc(), p.payeeAcc()) == 2);
        return p;
    }

    // ---- scenarios -------------------------------------------------------------------------------

    @Test
    void aCompletedTransferEmailsBothPartiesThroughTheWholeChain() {
        Pair p = knownPair();
        send(transferCompleted(UUID.randomUUID(), p.payerAcc(), p.payeeAcc()));

        awaitMails(p.payer(), 1);
        awaitMails(p.payee(), 1);
        assertThat(mailTo(p.payer()).getFirst().subject()).isEqualTo("You sent 30.00 EUR");
        assertThat(mailTo(p.payee()).getFirst().subject()).isEqualTo("You received 30.00 EUR");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "select count(*) from notification where customer_id in (?, ?) and status = 'SENT' and sent_at is not null",
                Integer.class, p.payer(), p.payee())).isEqualTo(2));
    }

    @Test
    void deliveryIsTrackedAndTheMessageIdIsStableForDuplicateDetection() {
        Pair p = knownPair();
        send(transferCompleted(UUID.randomUUID(), p.payerAcc(), p.payeeAcc()));
        awaitMails(p.payer(), 1);

        UUID notificationId = jdbc.queryForObject("select id from notification where customer_id = ?", UUID.class, p.payer());
        assertThat(mailTo(p.payer()).getFirst().messageId()).isEqualTo(notificationId + "@nextbank");
    }

    @Test
    void aFailedTransferEmailsOnlyThePayer() {
        Pair p = knownPair();
        send(transferFailed(UUID.randomUUID(), p.payerAcc(), p.payeeAcc()));

        awaitMails(p.payer(), 1);
        assertThat(mailTo(p.payer()).getFirst().subject()).isEqualTo("Your transfer of 500.00 EUR failed");
        assertThat(mailTo(p.payee())).isEmpty();
    }

    @Test
    void aTransferFailedByAnIntruderIsToldToTheIntruderNeverToTheAccountOwner() {
        Pair p = knownPair();                       // payer = the real owner of payerAcc
        UUID intruder = UUID.randomUUID();
        String failed = envelope(UUID.randomUUID(), "TransferFailed", ("{\"transferId\":\"%s\",\"initiatedBy\":\"%s\","
                + "\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\",\"amount\":{\"amount\":\"9.00\",\"currency\":\"EUR\"},"
                + "\"failureCode\":\"NOT_AUTHORIZED\"}").formatted(UUID.randomUUID(), intruder, p.payerAcc(), p.payeeAcc()));
        send(failed);

        awaitMails(intruder, 1);
        assertThat(mailTo(intruder).getFirst().subject()).isEqualTo("Your transfer of 9.00 EUR failed");
        assertThat(mailTo(p.payer())).as("the real owner is not alerted by someone else's refused attempt").isEmpty();
    }

    @Test
    void theSameEventDeliveredManyTimesSendsOneEmailPerRecipientOnly() throws Exception {
        Pair p = knownPair();
        UUID eventId = UUID.randomUUID();
        String event = transferCompleted(eventId, p.payerAcc(), p.payeeAcc());
        for (int i = 0; i < 5; i++) {
            send(event); // at-least-once delivery: the broker may deliver the same event repeatedly
        }

        awaitMails(p.payer(), 1);
        awaitMails(p.payee(), 1);
        Thread.sleep(3_000); // give any wrongly-processed duplicate time to show up
        assertThat(mailTo(p.payer())).hasSize(1);
        assertThat(mailTo(p.payee())).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from inbox where event_id = ?", Integer.class, eventId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from notification where event_id = ?", Integer.class, eventId)).isEqualTo(2);
    }

    @Test
    void aTransferThatOvertakesItsAccountEventsIsRetriedUntilTheyArriveThenDeliveredOnce() {
        UUID payerAcc = UUID.randomUUID(), payeeAcc = UUID.randomUUID(), payer = UUID.randomUUID(), payee = UUID.randomUUID();
        send(transferCompleted(UUID.randomUUID(), payerAcc, payeeAcc)); // arrives FIRST: owners unknown
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(mailTo(payer)).isEmpty());

        send(accountOpened(UUID.randomUUID(), payerAcc, payer));       // the missing facts arrive late
        send(accountOpened(UUID.randomUUID(), payeeAcc, payee));

        awaitMails(payer, 1);
        awaitMails(payee, 1);
    }

    @Test
    void aPoisonMessageIsParkedInTheDeadLetterQueueAndDoesNotBlockTheOthers() {
        String poison = "{\"this is\": not valid json";
        send(poison);
        Pair p = knownPair();                       // healthy traffic behind it
        send(transferCompleted(UUID.randomUUID(), p.payerAcc(), p.payeeAcc()));

        awaitMails(p.payer(), 1);                   // not blocked
        List<Message> parked = Floci.sqs().receiveMessage(b -> b.queueUrl(DLQ_URL).maxNumberOfMessages(10).waitTimeSeconds(1)).messages();
        await().atMost(Duration.ofSeconds(60)).until(() -> {
            var batch = Floci.sqs().receiveMessage(b -> b.queueUrl(DLQ_URL).maxNumberOfMessages(10).waitTimeSeconds(2)).messages();
            return batch.stream().anyMatch(m -> m.body().equals(poison)) || parked.stream().anyMatch(m -> m.body().equals(poison));
        });
    }

    @Test
    void anUnknownEventTypeIsAcknowledgedAndNeverDeadLettered() throws Exception {
        UUID eventId = UUID.randomUUID();
        send("{\"eventId\":\"" + eventId + "\",\"eventType\":\"LoyaltyPointsAwarded\",\"eventVersion\":1,\"data\":{}}");

        Thread.sleep(MAX_RECEIVES * 4_000L); // longer than it would take a rejected message to be dead-lettered
        var parked = Floci.sqs().receiveMessage(b -> b.queueUrl(DLQ_URL).maxNumberOfMessages(10).waitTimeSeconds(1)).messages();
        assertThat(parked).noneMatch(m -> m.body().contains(eventId.toString()));
        assertThat(jdbc.queryForObject("select count(*) from inbox where event_id = ?", Integer.class, eventId)).isZero();
    }

    @Test
    void eventsPublishedToTheTopicReachTheConsumerThroughRawDelivery() {
        UUID account = UUID.randomUUID(), customer = UUID.randomUUID();
        Floci.sns().publish(b -> b.topicArn(TOPIC_ARN).message(accountOpened(UUID.randomUUID(), account, customer)));

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "select count(*) from account_owner where account_id = ? and customer_id = ?", Integer.class, account, customer))
                .isEqualTo(1));
    }
}
