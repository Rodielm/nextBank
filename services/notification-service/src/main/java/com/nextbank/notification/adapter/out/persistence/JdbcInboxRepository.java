package com.nextbank.notification.adapter.out.persistence;

import com.nextbank.notification.application.port.InboxRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcInboxRepository implements InboxRepository {

    private final JdbcClient jdbc;

    JdbcInboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean recordIfNew(UUID eventId, Instant now) {
        // ON CONFLICT DO NOTHING: concurrent duplicates cannot both win, and nobody sees an exception
        return jdbc.sql("insert into inbox (event_id, processed_at) values (:id, :now) on conflict (event_id) do nothing")
                .param("id", eventId).param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC)).update() == 1;
    }
}
