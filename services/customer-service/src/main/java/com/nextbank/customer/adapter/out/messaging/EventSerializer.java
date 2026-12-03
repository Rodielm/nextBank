package com.nextbank.customer.adapter.out.messaging;

import com.nextbank.customer.application.event.CustomerBlocked;
import com.nextbank.customer.application.event.CustomerEmailChanged;
import com.nextbank.customer.application.event.CustomerEvent;
import com.nextbank.customer.application.event.CustomerRegistered;
import com.nextbank.customer.application.event.CustomerUnblocked;

import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns an in-process event into the wire envelope documented in contracts/events/README.md.
 * This class is the only place that knows the JSON shape; the contract test pins it to the golden examples.
 */
class EventSerializer {

    static final String SOURCE = "customer-service";
    static final int VERSION = 1;

    private final JsonMapper json;

    EventSerializer(JsonMapper json) {
        this.json = json;
    }

    String eventType(CustomerEvent event) {
        return switch (event) {
            case CustomerRegistered e -> "CustomerRegistered";
            case CustomerEmailChanged e -> "CustomerEmailChanged";
            case CustomerBlocked e -> "CustomerBlocked";
            case CustomerUnblocked e -> "CustomerUnblocked";
        };
    }

    String serialize(CustomerEvent event) {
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

    private Map<String, Object> data(CustomerEvent event) {
        return switch (event) {
            case CustomerRegistered e -> profile(e.customerId(), e.fullName(), e.email());
            case CustomerEmailChanged e -> profile(e.customerId(), e.fullName(), e.email());
            case CustomerBlocked e -> idOnly(e.customerId());
            case CustomerUnblocked e -> idOnly(e.customerId());
        };
    }

    private static Map<String, Object> idOnly(Object customerId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("customerId", customerId);
        return data;
    }

    private static Map<String, Object> profile(Object customerId, String fullName, String email) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("customerId", customerId);
        data.put("fullName", fullName);
        data.put("email", email);
        return data;
    }
}
