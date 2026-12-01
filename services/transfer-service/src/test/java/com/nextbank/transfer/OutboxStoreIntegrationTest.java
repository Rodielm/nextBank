package com.nextbank.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.nextbank.transfer.application.outbox.OutboxMessage;
import com.nextbank.transfer.application.outbox.OutboxStore;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class OutboxStoreIntegrationTest extends AbstractIntegrationTest {

    static final Duration LEASE = Duration.ofSeconds(30);
    @Autowired OutboxStore store;

    private void insert(int n) {
        OffsetDateTime at = OffsetDateTime.ofInstant(Instant.parse("2026-06-01T10:00:00Z"), ZoneOffset.UTC);
        for (int i = 0; i < n; i++) {
            jdbc.update("insert into outbox_event (id, event_type, event_version, aggregate_id, payload, occurred_at, "
                    + "created_at, next_attempt_at) values (?, 'TransferCompleted', 1, ?, '{}', ?, ?, ?)",
                    UUID.randomUUID(), UUID.randomUUID(), at, at.plusNanos(i * 1000L), at);
        }
    }

    @Test
    void claimsAreLeasedAndExpire() {
        insert(2);
        Instant now = Instant.parse("2026-06-01T11:00:00Z");
        assertThat(store.claimDue(10, now, LEASE)).hasSize(2);
        assertThat(store.claimDue(10, now.plusSeconds(1), LEASE)).isEmpty();
        assertThat(store.claimDue(10, now.plusSeconds(31), LEASE)).hasSize(2).allSatisfy(m -> assertThat(m.attempts()).isEqualTo(2));
    }

    @Test
    void aStaleLeaseHolderCannotConfirmAndAPublishedRowIsNeverClaimedAgain() {
        insert(1);
        Instant now = Instant.parse("2026-06-01T11:00:00Z");
        OutboxMessage slow = store.claimDue(1, now, LEASE).getFirst();
        OutboxMessage current = store.claimDue(1, now.plusSeconds(31), LEASE).getFirst();

        assertThat(store.markPublished(slow.id(), slow.token(), now.plusSeconds(32))).isFalse();
        assertThat(store.markPublished(current.id(), current.token(), now.plusSeconds(33))).isTrue();
        assertThat(store.claimDue(10, now.plusSeconds(1000), LEASE)).isEmpty();
    }

    @Test
    void claimsComeOldestFirst() {
        insert(5);
        List<OutboxMessage> claimed = store.claimDue(5, Instant.parse("2026-06-01T11:00:00Z"), LEASE);
        List<UUID> ids = claimed.stream().map(OutboxMessage::id).toList();
        List<UUID> byCreation = jdbc.queryForList("select id from outbox_event order by created_at", UUID.class);
        assertThat(ids).containsExactlyElementsOf(byCreation);
    }

    @Test
    void concurrentRelaysNeverClaimTheSameMessage() throws Exception {
        insert(60);
        Instant now = Instant.parse("2026-06-01T11:00:00Z");
        List<Callable<List<OutboxMessage>>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> {
                List<OutboxMessage> mine = new ArrayList<>();
                List<OutboxMessage> batch;
                while (!(batch = store.claimDue(5, now, LEASE)).isEmpty()) {
                    mine.addAll(batch);
                }
                return mine;
            });
        }
        var outcomes = ConcurrentRunner.runAll(8, tasks);
        Set<UUID> seen = new HashSet<>();
        int total = 0;
        for (var o : outcomes) {
            assertThat(o.error()).isNull();
            for (OutboxMessage m : o.value()) {
                total++;
                assertThat(seen.add(m.id())).isTrue();
            }
        }
        assertThat(total).isEqualTo(60);
    }
}
