package com.nextbank.transfer.adapter.out.messaging;

import com.nextbank.transfer.application.outbox.OutboxMessage;
import com.nextbank.transfer.application.outbox.OutboxStore;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Same lease-and-compare-and-set queue pattern as the transfer work queue (ADR-0009), applied to the outbox. */
@Component
class JdbcOutboxStore implements OutboxStore {

    private final JdbcClient jdbc;

    JdbcOutboxStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static OffsetDateTime utc(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    @Override
    public List<OutboxMessage> claimDue(int max, Instant now, Duration lease) {
        record Row(OutboxMessage message, Instant createdAt) {}
        return jdbc.sql("""
                update outbox_event
                   set lock_token = gen_random_uuid(), locked_until = :until, attempts = attempts + 1
                 where id in (select id from outbox_event
                               where published_at is null and next_attempt_at <= :now
                                 and (locked_until is null or locked_until <= :now)
                               order by created_at
                               limit :max
                               for update skip locked)
                returning id, event_type, payload, correlation_id, lock_token, attempts, created_at""")
                .param("until", utc(now.plus(lease))).param("now", utc(now)).param("max", max)
                .query((rs, i) -> new Row(new OutboxMessage(rs.getObject("id", UUID.class), rs.getString("event_type"),
                        rs.getString("payload"), rs.getString("correlation_id"),
                        rs.getObject("lock_token", UUID.class), rs.getInt("attempts")),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list().stream()
                .sorted(Comparator.comparing(Row::createdAt)) // RETURNING does not guarantee order
                .map(Row::message).toList();
    }

    @Override
    public boolean markPublished(UUID id, UUID token, Instant now) {
        return jdbc.sql("""
                update outbox_event set published_at = :now, lock_token = null, locked_until = null
                 where id = :id and published_at is null and lock_token = :token""")
                .param("now", utc(now)).param("id", id).param("token", token).update() == 1;
    }

    @Override
    public boolean reschedule(UUID id, UUID token, Instant nextAttemptAt, Instant now) {
        return jdbc.sql("""
                update outbox_event set next_attempt_at = :next, lock_token = null, locked_until = null
                 where id = :id and published_at is null and lock_token = :token""")
                .param("next", utc(nextAttemptAt)).param("id", id).param("token", token).update() == 1;
    }
}
