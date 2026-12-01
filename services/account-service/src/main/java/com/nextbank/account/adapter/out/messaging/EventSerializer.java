package com.nextbank.account.adapter.out.messaging;

import com.nextbank.account.application.event.AccountEvent;
import com.nextbank.account.application.event.AccountOpened;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns an in-process event into the wire envelope documented in contracts/events/README.md.
 * This class is the only place that knows the JSON shape; the contract test pins it to the golden examples.
 */
class EventSerializer {

    static final String SOURCE = "account-service";
    static final int VERSION = 1;

    private final JsonMapper json;

    EventSerializer(JsonMapper json) {
        this.json = json;
    }

    String eventType(AccountEvent event) {
        return switch (event) {
            case AccountOpened e -> "AccountOpened";
        };
    }

    String serialize(AccountEvent event) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", event.eventId());
        envelope.put("eventType", eventType(event));
        envelope.put("eventVersion", VERSION);
        envelope.put("source", SOURCE);
        envelope.put("occurredAt", event.occurredAt());
        if (event.correlationId() != null) {
            envelope.put("correlationId", event.correlationId());
        }
        envelope.put("data", data(event));
        return json.writeValueAsString(envelope);
    }

    private Map<String, Object> data(AccountEvent event) {
        return switch (event) {
            case AccountOpened e -> {
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("accountId", e.accountId());
                data.put("customerId", e.customerId());
                data.put("currency", e.currency());
                yield data;
            }
        };
    }
}
