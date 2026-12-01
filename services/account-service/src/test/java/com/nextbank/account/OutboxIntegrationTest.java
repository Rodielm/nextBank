package com.nextbank.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nextbank.account.application.AccountLifecycleService;
import com.nextbank.account.application.event.AccountOpened;
import com.nextbank.account.application.outbox.OutboxMessage;
import com.nextbank.account.application.outbox.OutboxStore;
import com.nextbank.account.application.port.EventPublisher;
import com.nextbank.account.domain.CustomerId;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class OutboxIntegrationTest {

    static final Currency EUR = Currency.getInstance("EUR");
    static final Instant T0 = Instant.parse("2026-06-01T10:00:00Z");

    @Autowired AccountLifecycleService lifecycle;
    @Autowired EventPublisher publisher;
    @Autowired OutboxStore store;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    @BeforeEach
    void clean() {
        jdbc.execute("delete from outbox_event");
    }

    private int outboxRows() {
        return jdbc.queryForObject("select count(*) from outbox_event", Integer.class);
    }

    @Test
    void openingAnAccountStoresAnAccountOpenedEventInTheSameTransaction() {
        UUID customer = UUID.randomUUID();
        MDC.put("correlationId", "trace-outbox");
        UUID accountId;
        try {
            accountId = lifecycle.open(Callers.ADMIN, new CustomerId(customer), EUR).id().value();
        } finally {
            MDC.remove("correlationId");
        }

        var row = jdbc.queryForMap("select * from outbox_event");
        assertThat(row.get("event_type")).isEqualTo("AccountOpened");
        assertThat(row.get("aggregate_id")).isEqualTo(accountId);
        assertThat(row.get("correlation_id")).isEqualTo("trace-outbox");
        assertThat(row.get("published_at")).isNull();
        assertThat((String) row.get("payload")).contains(accountId.toString()).contains(customer.toString())
                .contains("\"eventType\":\"AccountOpened\"");
    }

    @Test
    void aRolledBackBusinessTransactionLeavesNeitherTheAccountNorTheEvent() {
        UUID customer = UUID.randomUUID();
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            lifecycle.open(Callers.ADMIN, new CustomerId(customer), EUR); // joins this transaction, writes account + outbox row
            throw new IllegalStateException("something later in the use case failed");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(outboxRows()).as("no event for a change that never happened").isZero();
        assertThat(jdbc.queryForObject("select count(*) from account where customer_id = ?", Integer.class, customer)).isZero();
    }

    @Test
    void anEventCannotBeStoredOutsideABusinessTransaction() {
        var orphan = new AccountOpened(UUID.randomUUID(), T0, null, UUID.randomUUID(), UUID.randomUUID(), "EUR");
        assertThatThrownBy(() -> publisher.publish(orphan)).isInstanceOf(IllegalTransactionStateException.class);
        assertThat(outboxRows()).isZero();
    }

    @Test
    void aFailedOpeningStoresNoEvent() {
        assertThatThrownBy(() -> lifecycle.open(Callers.ADMIN, new CustomerId(UUID.randomUUID()), Currency.getInstance("USD")))
                .isInstanceOf(RuntimeException.class);
        assertThat(outboxRows()).isZero();
    }

    // ---- the store as a multi-replica-safe queue -------------------------------------------------

    private void openAccounts(int n) {
        for (int i = 0; i < n; i++) {
            lifecycle.open(Callers.ADMIN, new CustomerId(UUID.randomUUID()), EUR);
        }
    }

    @Test
    void claimsAreLeasedAndExpireSoAnotherRelayCanTakeOver() {
        openAccounts(2);
        Instant now = Instant.now();
        List<OutboxMessage> first = store.claimDue(10, now, Duration.ofSeconds(30));
        assertThat(first).hasSize(2);
        assertThat(store.claimDue(10, now.plusSeconds(1), Duration.ofSeconds(30))).as("leased").isEmpty();

        List<OutboxMessage> takeover = store.claimDue(10, now.plusSeconds(31), Duration.ofSeconds(30));
        assertThat(takeover).hasSize(2).allSatisfy(m -> assertThat(m.attempts()).isEqualTo(2));
    }

    @Test
    void aStaleLeaseHolderCannotConfirmAPublication() {
        openAccounts(1);
        Instant now = Instant.now();
        OutboxMessage slow = store.claimDue(1, now, Duration.ofSeconds(30)).getFirst();
        OutboxMessage current = store.claimDue(1, now.plusSeconds(31), Duration.ofSeconds(30)).getFirst();

        assertThat(store.markPublished(slow.id(), slow.token(), now.plusSeconds(32))).isFalse();
        assertThat(store.markPublished(current.id(), current.token(), now.plusSeconds(33))).isTrue();
        assertThat(store.markPublished(current.id(), current.token(), now.plusSeconds(34))).as("only once").isFalse();
        assertThat(store.claimDue(10, now.plusSeconds(100), Duration.ofSeconds(30))).isEmpty();
    }

    @Test
    void rescheduledMessagesWaitForTheirNextAttempt() {
        openAccounts(1);
        Instant now = Instant.now();
        OutboxMessage m = store.claimDue(1, now, Duration.ofSeconds(30)).getFirst();
        assertThat(store.reschedule(m.id(), m.token(), now.plusSeconds(60), now)).isTrue();

        assertThat(store.claimDue(1, now.plusSeconds(59), Duration.ofSeconds(30))).isEmpty();
        assertThat(store.claimDue(1, now.plusSeconds(60), Duration.ofSeconds(30))).hasSize(1);
    }

    @Test
    void concurrentRelaysNeverClaimTheSameMessage() throws Exception {
        openAccounts(60);
        Instant now = Instant.now();
        List<Callable<List<OutboxMessage>>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> {
                List<OutboxMessage> mine = new ArrayList<>();
                List<OutboxMessage> batch;
                while (!(batch = store.claimDue(5, now, Duration.ofSeconds(30))).isEmpty()) {
                    mine.addAll(batch);
                }
                return mine;
            });
        }
        var outcomes = ConcurrentRunner.runAll(8, tasks);

        assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
        Set<UUID> seen = new HashSet<>();
        int total = 0;
        for (var o : outcomes) {
            for (OutboxMessage m : o.value()) {
                total++;
                assertThat(seen.add(m.id())).as("claimed twice: " + m.id()).isTrue();
            }
        }
        assertThat(total).isEqualTo(60);
    }
}
