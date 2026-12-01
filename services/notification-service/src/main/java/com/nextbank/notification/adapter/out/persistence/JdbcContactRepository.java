package com.nextbank.notification.adapter.out.persistence;

import com.nextbank.notification.application.port.ContactRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcContactRepository implements ContactRepository {

    private final JdbcClient jdbc;

    JdbcContactRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void upsertIfNewer(UUID customerId, String email, Instant occurredAt, Instant learnedAt) {
        jdbc.sql("""
                insert into customer_contact (customer_id, email, occurred_at, learned_at)
                values (:c, :email, :occurred, :learned)
                on conflict (customer_id) do update
                   set email = excluded.email, occurred_at = excluded.occurred_at, learned_at = excluded.learned_at
                 where customer_contact.occurred_at < excluded.occurred_at""")
                .param("c", customerId).param("email", email)
                .param("occurred", OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC))
                .param("learned", OffsetDateTime.ofInstant(learnedAt, ZoneOffset.UTC)).update();
    }

    @Override
    public Optional<String> findEmail(UUID customerId) {
        return jdbc.sql("select email from customer_contact where customer_id = :c").param("c", customerId)
                .query(String.class).optional();
    }
}
