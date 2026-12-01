package com.nextbank.notification.adapter.out.persistence;

import com.nextbank.notification.application.port.AccountOwnerRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcAccountOwnerRepository implements AccountOwnerRepository {

    private final JdbcClient jdbc;

    JdbcAccountOwnerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void upsert(UUID accountId, UUID customerId, Instant now) {
        jdbc.sql("""
                insert into account_owner (account_id, customer_id, learned_at) values (:a, :c, :now)
                on conflict (account_id) do update set customer_id = excluded.customer_id""")
                .param("a", accountId).param("c", customerId)
                .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC)).update();
    }

    @Override
    public Optional<UUID> findCustomer(UUID accountId) {
        return jdbc.sql("select customer_id from account_owner where account_id = :a").param("a", accountId)
                .query(UUID.class).optional();
    }
}
