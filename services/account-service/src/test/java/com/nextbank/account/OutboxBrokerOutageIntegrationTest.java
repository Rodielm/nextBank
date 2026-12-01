package com.nextbank.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nextbank.account.application.AccountLifecycleService;
import com.nextbank.account.application.outbox.MessagePublisher;
import com.nextbank.account.application.outbox.OutboxMessage;
import com.nextbank.account.application.outbox.PublishFailedException;
import com.nextbank.account.domain.CustomerId;
import java.time.Duration;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/** Broker outage: events must accumulate durably, then flush in full once the broker is back. */
@Import({TestcontainersConfiguration.class, OutboxBrokerOutageIntegrationTest.SwitchableBroker.class})
@SpringBootTest(properties = {
        "nextbank.outbox.relay.enabled=true",
        "nextbank.outbox.relay.poll-interval=50ms",
        "nextbank.outbox.relay.retry.base=20ms",
        "nextbank.outbox.relay.retry.cap=100ms",
        "nextbank.messaging.account-events-topic-arn=arn:aws:sns:eu-west-1:000000000000:unused"})
class OutboxBrokerOutageIntegrationTest {

    static final AtomicBoolean BROKER_UP = new AtomicBoolean(true);
    static final List<UUID> DELIVERED = new CopyOnWriteArrayList<>();

    @TestConfiguration
    static class SwitchableBroker {
        @Bean
        @Primary
        MessagePublisher switchableBroker() {
            return (OutboxMessage m) -> {
                if (!BROKER_UP.get()) {
                    throw new PublishFailedException("broker unreachable", null);
                }
                DELIVERED.add(m.id());
            };
        }
    }

    @Autowired AccountLifecycleService lifecycle;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        BROKER_UP.set(true);
        await().atMost(Duration.ofSeconds(10)).until(() ->
                jdbc.queryForObject("select count(*) from outbox_event where published_at is null", Integer.class) == 0);
        DELIVERED.clear();
    }

    private int unpublished() {
        return jdbc.queryForObject("select count(*) from outbox_event where published_at is null", Integer.class);
    }

    @Test
    void eventsAccumulateWhileTheBrokerIsDownThenAllFlushWithNoneLost() {
        BROKER_UP.set(false);
        for (int i = 0; i < 5; i++) {
            lifecycle.open(Callers.ADMIN, new CustomerId(UUID.randomUUID()), Currency.getInstance("EUR"));
        }

        // the relay keeps trying and failing; nothing is dropped and nothing is marked published
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                "select min(attempts) from outbox_event where published_at is null", Integer.class) >= 2);
        assertThat(unpublished()).isEqualTo(5);
        assertThat(DELIVERED).isEmpty();

        BROKER_UP.set(true);

        await().atMost(Duration.ofSeconds(10)).until(() -> unpublished() == 0);
        assertThat(DELIVERED).hasSize(5).doesNotHaveDuplicates();
    }

    @Test
    void newBusinessWorkIsNeverBlockedByAnOutage() {
        BROKER_UP.set(false);
        long start = System.nanoTime();
        for (int i = 0; i < 10; i++) {
            lifecycle.open(Callers.ADMIN, new CustomerId(UUID.randomUUID()), Currency.getInstance("EUR"));
        }
        assertThat(Duration.ofNanos(System.nanoTime() - start)).as("the request path never touches the broker")
                .isLessThan(Duration.ofSeconds(5));
        assertThat(unpublished()).isEqualTo(10);
    }
}
