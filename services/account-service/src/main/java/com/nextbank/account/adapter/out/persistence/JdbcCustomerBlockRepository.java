package com.nextbank.account.adapter.out.persistence;

import com.nextbank.account.application.port.CustomerBlockRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcCustomerBlockRepository implements CustomerBlockRepository {

    private final JdbcClient jdbc;

    JdbcCustomerBlockRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isBlocked(UUID customerId) {
        return jdbc.sql("select blocked from customer_block where customer_id = :id").param("id", customerId)
                .query(Boolean.class).optional().orElse(false);
    }

    @Override
    public boolean record(UUID customerId, boolean blocked, Instant occurredAt, Instant now) {
        // One statement: the insert, or the update only when the event is strictly newer than the stored state.
        return jdbc.sql("""
                insert into customer_block (customer_id, blocked, as_of, updated_at)
                values (:id, :blocked, :asOf, :now)
                on conflict (customer_id) do update
                   set blocked = excluded.blocked, as_of = excluded.as_of, updated_at = excluded.updated_at
                 where customer_block.as_of < excluded.as_of""")
                .param("id", customerId).param("blocked", blocked)
                .param("asOf", OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC))
                .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC)).update() == 1;
    }
}
