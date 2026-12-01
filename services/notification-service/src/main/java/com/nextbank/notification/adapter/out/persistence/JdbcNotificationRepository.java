package com.nextbank.notification.adapter.out.persistence;

import com.nextbank.notification.application.ClaimedNotification;
import com.nextbank.notification.application.port.NotificationRepository;
import com.nextbank.notification.domain.Notification;
import com.nextbank.notification.domain.NotificationKind;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The notification table is also the durable queue of the dispatcher (same lease pattern as ADR-0009). */
@Repository
class JdbcNotificationRepository implements NotificationRepository {

    private final JdbcClient jdbc;

    JdbcNotificationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static OffsetDateTime utc(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    @Override
    public boolean insertIfAbsent(Notification n, Instant now) {
        return jdbc.sql("""
                insert into notification (id, event_id, customer_id, kind, to_address, subject, body, status,
                                          next_attempt_at, created_at)
                values (:id, :event, :customer, :kind, :to, :subject, :body, 'PENDING', :now, :now)
                on conflict (event_id, customer_id, kind) do nothing""")
                .param("id", n.id()).param("event", n.eventId()).param("customer", n.customerId())
                .param("kind", n.kind().name()).param("to", n.toAddress()).param("subject", n.subject())
                .param("body", n.body()).param("now", utc(now)).update() == 1;
    }

    @Override
    public List<ClaimedNotification> claimDue(int max, Instant now, Duration lease) {
        return jdbc.sql("""
                update notification
                   set lock_token = gen_random_uuid(), locked_until = :until, attempts = attempts + 1
                 where id in (select id from notification
                               where status = 'PENDING' and next_attempt_at <= :now
                                 and (locked_until is null or locked_until <= :now)
                               order by next_attempt_at
                               limit :max
                               for update skip locked)
                returning id, event_id, customer_id, kind, to_address, subject, body, lock_token, attempts""")
                .param("until", utc(now.plus(lease))).param("now", utc(now)).param("max", max)
                .query((rs, i) -> new ClaimedNotification(new Notification(rs.getObject("id", UUID.class),
                        rs.getObject("event_id", UUID.class), rs.getObject("customer_id", UUID.class),
                        NotificationKind.valueOf(rs.getString("kind")), rs.getString("to_address"),
                        rs.getString("subject"), rs.getString("body")), rs.getObject("lock_token", UUID.class),
                        rs.getInt("attempts")))
                .list();
    }

    @Override
    public boolean markSent(UUID id, UUID token, Instant now) {
        return jdbc.sql("""
                update notification set status = 'SENT', sent_at = :now, last_error = null, lock_token = null,
                       locked_until = null
                 where id = :id and status = 'PENDING' and lock_token = :token""")
                .param("now", utc(now)).param("id", id).param("token", token).update() == 1;
    }

    @Override
    public boolean markFailed(UUID id, UUID token, String error, Instant now) {
        return jdbc.sql("""
                update notification set status = 'FAILED', last_error = :error, lock_token = null, locked_until = null
                 where id = :id and status = 'PENDING' and lock_token = :token""")
                .param("error", error).param("id", id).param("token", token).update() == 1;
    }

    @Override
    public boolean reschedule(UUID id, UUID token, Instant nextAttemptAt, String error, Instant now) {
        return jdbc.sql("""
                update notification set next_attempt_at = :next, last_error = :error, lock_token = null,
                       locked_until = null
                 where id = :id and status = 'PENDING' and lock_token = :token""")
                .param("next", utc(nextAttemptAt)).param("error", error).param("id", id).param("token", token)
                .update() == 1;
    }
}
