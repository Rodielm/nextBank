package com.nextbank.customer.adapter.out.messaging;

import com.nextbank.customer.application.event.CustomerEvent;
import com.nextbank.customer.application.port.EventPublisher;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the event to the outbox table. MANDATORY propagation: calling this outside a business transaction is
 * a bug (the event could be stored while the change is not), so it fails loudly instead.
 */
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
    public void publish(CustomerEvent event) {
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
