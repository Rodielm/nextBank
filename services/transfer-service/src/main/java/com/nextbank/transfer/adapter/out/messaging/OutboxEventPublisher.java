package com.nextbank.transfer.adapter.out.messaging;

import com.nextbank.transfer.application.event.TransferEvent;
import com.nextbank.transfer.application.port.EventPublisher;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** MANDATORY propagation: storing an event outside the transaction of its business change is a bug. */
@Component
class OutboxEventPublisher implements EventPublisher {

    private final JdbcClient jdbc;
    private final EventSerializer serializer;

    OutboxEventPublisher(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.serializer = new EventSerializer(json);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(TransferEvent event) {
        OffsetDateTime occurred = OffsetDateTime.ofInstant(event.occurredAt(), ZoneOffset.UTC);
        jdbc.sql("""
                insert into outbox_event (id, event_type, event_version, aggregate_id, payload, correlation_id,
                                          occurred_at, created_at, next_attempt_at)
                values (:id, :type, :version, :aggregate, :payload, :corr, :occurred, :occurred, :occurred)""")
                .param("id", event.eventId()).param("type", serializer.eventType(event))
                .param("version", EventSerializer.VERSION).param("aggregate", event.aggregateId())
                .param("payload", serializer.serialize(event)).param("corr", event.correlationId())
                .param("occurred", occurred).update();
    }
}
